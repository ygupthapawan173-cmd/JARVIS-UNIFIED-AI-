package com.jarvis.assistant.myra.voice

/** Worker-confined session lifecycle. A release timeout never grants the next owner access. */
internal enum class MyraRuntimePhase { NEW, CONNECTING, ACTIVE, STOPPING, RELEASED, BLOCKED }

internal interface MyraRuntimePort {
    fun connect(): Long
    fun ready(token: Long): Boolean
    fun openAudio(): Boolean
    fun pump(token: Long): Boolean
    fun closeAudio(): Boolean
    fun disconnect(token: Long)
    fun terminal(token: Long): Boolean
}

internal class MyraRuntimeDriver(
    private val port: MyraRuntimePort,
    private val authorized: () -> Boolean,
    private val clockMs: () -> Long,
    private val stopTimeoutMs: Long = 5_000L
) {
    private val worker = Thread.currentThread()
    private var token: Long? = null
    private var stopAt = 0L
    private var audioReleased = false
    private var terminal = false
    var phase = MyraRuntimePhase.NEW
        private set

    private fun assertWorker() = check(Thread.currentThread() === worker)
    private fun allowed() = runCatching { authorized() }.getOrDefault(false)

    fun start(): Boolean {
        assertWorker()
        if (phase != MyraRuntimePhase.NEW || !allowed()) return false
        phase = MyraRuntimePhase.CONNECTING
        return try {
            token = port.connect()
            true
        } catch (_: Exception) {
            // A failed connect without a generation cannot prove socket termination.
            stop()
            false
        }
    }

    fun tick() {
        assertWorker()
        if (phase == MyraRuntimePhase.CONNECTING || phase == MyraRuntimePhase.ACTIVE) {
            val t = token ?: return stop()
            if (!allowed()) return stop()
            try {
                if (port.terminal(t)) {
                    terminal = true
                    return stop()
                }
                if (phase == MyraRuntimePhase.CONNECTING && port.ready(t)) {
                    if (!allowed() || !port.openAudio()) return stop()
                    phase = MyraRuntimePhase.ACTIVE
                }
                if (phase == MyraRuntimePhase.ACTIVE && (!allowed() || !port.pump(t))) stop()
            } catch (_: Exception) { stop() }
        }
        if (phase == MyraRuntimePhase.STOPPING || phase == MyraRuntimePhase.BLOCKED) {
            val t = token
            if (t != null && !terminal) terminal = runCatching { port.terminal(t) }.getOrDefault(false)
            if (audioReleased && terminal) phase = MyraRuntimePhase.RELEASED
            else if (clockMs() - stopAt >= stopTimeoutMs) phase = MyraRuntimePhase.BLOCKED
        }
    }

    fun stop() {
        assertWorker()
        if (phase == MyraRuntimePhase.RELEASED || phase == MyraRuntimePhase.STOPPING || phase == MyraRuntimePhase.BLOCKED) return
        if (phase == MyraRuntimePhase.NEW) {
            phase = MyraRuntimePhase.RELEASED
            return
        }
        phase = MyraRuntimePhase.STOPPING
        stopAt = clockMs()
        audioReleased = runCatching { port.closeAudio() }.getOrDefault(false)
        token?.let { t -> runCatching { port.disconnect(t) } }
        if (audioReleased && terminal) phase = MyraRuntimePhase.RELEASED
    }
}
