package com.jarvis.assistant.nexus

/**
 * Local-only session bookkeeping. Does not capture screens, access other apps,
 * send data, execute gestures or request permissions.
 * Supply a monotonic clock (SystemClock.elapsedRealtime on Android).
 */
class NexusSessionCore(
    private val nowMs: () -> Long,
    private val durationMs: Long = 60_000L
) {
    enum class State { IDLE, ACTIVE, STOPPED, EXPIRED }
    data class Snapshot(val state: State, val remainingMs: Long)
    private var state = State.IDLE
    private var startedAt = 0L

    init { require(durationMs in 1L..60_000L) }

    @Synchronized
    fun startPreview(userInitiated: Boolean, deviceUnlocked: Boolean): Boolean {
        if (!userInitiated || !deviceUnlocked) return false
        val now = nowMs()
        refresh(now)
        if (state == State.ACTIVE) return false
        startedAt = now
        state = State.ACTIVE
        return true
    }

    @Synchronized
    fun stop() {
        if (state == State.ACTIVE) state = State.STOPPED
    }

    @Synchronized
    fun snapshot(deviceUnlocked: Boolean): Snapshot {
        if (!deviceUnlocked) stop()
        val now = nowMs()
        refresh(now)
        return Snapshot(state, if (state == State.ACTIVE)
            (durationMs - (now - startedAt)).coerceIn(0L, durationMs) else 0L)
    }

    private fun refresh(now: Long) {
        if (state == State.ACTIVE &&
            (now < startedAt || now - startedAt >= durationMs)) {
            state = State.EXPIRED
        }
    }
}
