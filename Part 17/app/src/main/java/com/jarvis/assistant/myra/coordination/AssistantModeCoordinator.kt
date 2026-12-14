package com.jarvis.assistant.myra.coordination

import java.util.Locale

/** Pure state machine. The Android adapter must execute effects and acknowledge actual resource release. */
enum class AssistantMode { JARVIS, MYRA }
enum class ModePhase { IDLE, STOPPING, STARTING, ACTIVE, CLEANUP }

data class ModeSnapshot(
    val phase: ModePhase = ModePhase.IDLE,
    val owner: AssistantMode? = null,
    val requested: AssistantMode? = null,
    val ticket: Long = 0,
    val blocked: Boolean = false
)

sealed interface ModeEffect {
    data class Stop(val mode: AssistantMode, val ticket: Long) : ModeEffect
    data class Start(val mode: AssistantMode, val ticket: Long) : ModeEffect
    data object NoChange : ModeEffect
    data object Busy : ModeEffect
    data object Stale : ModeEffect
}

/** No Android calls, network calls, permission changes or cross-persona settings mutations. */
class AssistantModeCoordinator(initialOwner: AssistantMode? = null) {
    private var state = ModeSnapshot(
        phase = if (initialOwner == null) ModePhase.IDLE else ModePhase.ACTIVE,
        owner = initialOwner
    )

    @Synchronized fun snapshot(): ModeSnapshot = state

    /** A null target requests a stop. A second request during a handoff is rejected as busy. */
    @Synchronized fun request(target: AssistantMode?): ModeEffect {
        if (state.phase != ModePhase.IDLE && state.phase != ModePhase.ACTIVE) return ModeEffect.Busy
        if (state.owner == target) return ModeEffect.NoChange
        val ticket = Math.addExact(state.ticket, 1L)
        val old = state.owner
        if (old != null) {
            state = ModeSnapshot(ModePhase.STOPPING, old, target, ticket)
            return ModeEffect.Stop(old, ticket)
        }
        val next = requireNotNull(target)
        state = ModeSnapshot(ModePhase.STARTING, next, next, ticket)
        return ModeEffect.Start(next, ticket)
    }

    /** Invoke only after recorder, playback, socket and pending reconnect jobs are actually stopped. */
    @Synchronized fun stopped(mode: AssistantMode, ticket: Long): ModeEffect {
        if (ticket != state.ticket || mode != state.owner ||
            state.phase !in setOf(ModePhase.STOPPING, ModePhase.CLEANUP)) return ModeEffect.Stale
        val next = if (state.phase == ModePhase.CLEANUP) null else state.requested
        if (next == null) {
            state = ModeSnapshot(ticket = ticket)
            return ModeEffect.NoChange
        }
        state = ModeSnapshot(ModePhase.STARTING, next, next, ticket)
        return ModeEffect.Start(next, ticket)
    }

    @Synchronized fun started(mode: AssistantMode, ticket: Long): ModeEffect {
        if (ticket != state.ticket || mode != state.owner || state.phase != ModePhase.STARTING) return ModeEffect.Stale
        state = ModeSnapshot(ModePhase.ACTIVE, mode, mode, ticket)
        return ModeEffect.NoChange
    }

    /** Failed startup may still hold resources. Never start another mode before cleanup is acknowledged. */
    @Synchronized fun startFailed(mode: AssistantMode, ticket: Long): ModeEffect {
        if (ticket != state.ticket || mode != state.owner || state.phase != ModePhase.STARTING) return ModeEffect.Stale
        state = ModeSnapshot(ModePhase.CLEANUP, mode, null, ticket)
        return ModeEffect.Stop(mode, ticket)
    }

    /** A stop timeout must not be interpreted as proof that the microphone is free. */
    @Synchronized fun stopFailed(mode: AssistantMode, ticket: Long): ModeEffect {
        if (ticket != state.ticket || mode != state.owner ||
            state.phase !in setOf(ModePhase.STOPPING, ModePhase.CLEANUP)) return ModeEffect.Stale
        state = state.copy(blocked = true)
        return ModeEffect.NoChange
    }

    @Synchronized fun retryStop(): ModeEffect {
        val owner = state.owner ?: return ModeEffect.NoChange
        if (!state.blocked || state.phase !in setOf(ModePhase.STOPPING, ModePhase.CLEANUP)) return ModeEffect.NoChange
        state = state.copy(blocked = false)
        return ModeEffect.Stop(owner, state.ticket)
    }
}

/** Routes a verified wake transcript only; this is not an acoustic recognizer or owner-authentication engine. */
object VerifiedWakeRouter {
    fun route(transcript: String, verified: Boolean, myraEnabled: Boolean): AssistantMode? {
        if (!verified) return null
        return when (transcript.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")) {
            "hey jarvis" -> AssistantMode.JARVIS
            "hey myra" -> if (myraEnabled) AssistantMode.MYRA else null
            else -> null
        }
    }
}
