package com.jarvis.assistant.myra.coordination

/**
 * Evidence supplied by the real service teardown, not inferred from elapsed time or a null reference.
 * The host must stop producers before reporting recorder/socket release.
 */
internal data class ReleaseEvidence(
    val wakeRecorderReleased: Boolean,
    val liveRecorderReleased: Boolean,
    val playbackReleased: Boolean,
    val transportTerminated: Boolean,
    val producersJoined: Boolean
) {
    fun complete() = wakeRecorderReleased && liveRecorderReleased && playbackReleased &&
        transportTerminated && producersJoined
}

internal data class WakeWordSample(val word: String, val confidence: Double)

/** Exact final MYRA phrase only; confidence is acoustic evidence, not speaker identity. */
internal object MyraWakeCandidate {
    fun matches(words: List<WakeWordSample>, finalResult: Boolean): Boolean {
        if (!finalResult || words.size != 2) return false
        if (words.any { !it.confidence.isFinite() || it.confidence !in 0.0..1.0 }) return false
        return words[0].word.equals("hey", ignoreCase = true) &&
            words[1].word.equals("myra", ignoreCase = true) &&
            words[0].confidence >= 0.55 && words[1].confidence >= 0.65
    }
}

/**
 * Worker-confined bridge between verified wake events, mode coordinator and host runtime.
 * No OS permission or speaker authorization is granted here. Host must actually stop its
 * workers, and call released only with positive evidence from that exact handoff.
 */
internal class MyraHandoffBridge(
    initialOwner: AssistantMode?,
    private val mayStartMyra: () -> Boolean,
    private val dispatch: (ModeEffect) -> Unit
) {
    private val worker = Thread.currentThread()
    private val coordinator = AssistantModeCoordinator(initialOwner)

    private fun onWorker() = check(Thread.currentThread() === worker)
    private fun allowed() = runCatching { mayStartMyra() }.getOrDefault(false)
    fun snapshot(): ModeSnapshot { onWorker(); return coordinator.snapshot() }

    fun wake(transcript: String, verified: Boolean, myraEnabled: Boolean): ModeEffect {
        onWorker()
        val target = VerifiedWakeRouter.route(transcript, verified, myraEnabled)
            ?: return ModeEffect.NoChange
        return request(target)
    }

    fun request(target: AssistantMode?): ModeEffect {
        onWorker()
        if (target == AssistantMode.MYRA && !allowed()) return ModeEffect.NoChange
        return deliver(coordinator.request(target))
    }

    /** Checked immediately before opening the recorder, and continuously during capture. */
    fun holdsLease(mode: AssistantMode, ticket: Long): Boolean {
        onWorker()
        val s = coordinator.snapshot()
        return s.owner == mode && s.ticket == ticket &&
            s.phase in setOf(ModePhase.STARTING, ModePhase.ACTIVE) &&
            (mode != AssistantMode.MYRA || allowed())
    }

    fun started(mode: AssistantMode, ticket: Long): ModeEffect {
        onWorker()
        val s = coordinator.snapshot()
        if (s.owner != mode || s.ticket != ticket || s.phase != ModePhase.STARTING) return ModeEffect.Stale
        return if (mode == AssistantMode.MYRA && !allowed()) deliver(coordinator.startFailed(mode, ticket))
        else coordinator.started(mode, ticket)
    }

    fun startFailed(mode: AssistantMode, ticket: Long): ModeEffect {
        onWorker()
        return deliver(coordinator.startFailed(mode, ticket))
    }

    fun released(mode: AssistantMode, ticket: Long, evidence: ReleaseEvidence): ModeEffect {
        onWorker()
        val s = coordinator.snapshot()
        if (s.owner != mode || s.ticket != ticket ||
            s.phase !in setOf(ModePhase.STOPPING, ModePhase.CLEANUP)) return ModeEffect.Stale
        if (!evidence.complete()) return coordinator.stopFailed(mode, ticket)
        return deliver(coordinator.stopped(mode, ticket))
    }

    fun retryStop(): ModeEffect { onWorker(); return deliver(coordinator.retryStop()) }

    /** Called on permission/consent/owner authorization changes. */
    fun recheck(): ModeEffect {
        onWorker()
        val s = coordinator.snapshot()
        if (s.owner != AssistantMode.MYRA || allowed()) return ModeEffect.NoChange
        return when (s.phase) {
            ModePhase.STARTING -> deliver(coordinator.startFailed(AssistantMode.MYRA, s.ticket))
            ModePhase.ACTIVE -> deliver(coordinator.request(null))
            else -> ModeEffect.NoChange
        }
    }

    private fun deliver(effect: ModeEffect): ModeEffect {
        if (effect is ModeEffect.Start && effect.mode == AssistantMode.MYRA && !allowed()) {
            // Authorization may disappear while JARVIS is being stopped. No MYRA start dispatched.
            return deliver(coordinator.startFailed(effect.mode, effect.ticket))
        }
        if (effect is ModeEffect.Start || effect is ModeEffect.Stop) {
            try { dispatch(effect) } catch (_: Exception) {
                return when (effect) {
                    is ModeEffect.Start -> deliver(coordinator.startFailed(effect.mode, effect.ticket))
                    is ModeEffect.Stop -> coordinator.stopFailed(effect.mode, effect.ticket)
                    else -> ModeEffect.NoChange
                }
            }
        }
        return effect
    }
}
