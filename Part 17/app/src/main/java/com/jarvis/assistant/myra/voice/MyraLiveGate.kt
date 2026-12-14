package com.jarvis.assistant.myra.voice

/** Transport readiness is not proof of Android microphone ownership. */
internal enum class LivePhase { IDLE, CONNECTING, SETUP, READY, STOPPING }
internal class MyraLiveGate {
    var phase = LivePhase.IDLE
        private set
    var generation = 0L
        private set
    fun begin(): Long {
        check(phase == LivePhase.IDLE)
        generation = Math.addExact(generation, 1L)
        phase = LivePhase.CONNECTING
        return generation
    }
    fun opened(token: Long): Boolean = advance(token, LivePhase.CONNECTING, LivePhase.SETUP)
    fun ready(token: Long): Boolean = advance(token, LivePhase.SETUP, LivePhase.READY)
    fun canSend(token: Long): Boolean = token == generation && phase == LivePhase.READY
    fun stop(token: Long): Boolean {
        if (token != generation || phase == LivePhase.IDLE || phase == LivePhase.STOPPING) return false
        phase = LivePhase.STOPPING
        return true
    }
    fun ended(token: Long): Boolean {
        if (token != generation || phase == LivePhase.IDLE) return false
        phase = LivePhase.IDLE
        return true
    }
    private fun advance(token: Long, from: LivePhase, to: LivePhase): Boolean {
        if (token != generation || phase != from) return false
        phase = to
        return true
    }
    companion object {
        const val MAX_INPUT_BYTES = 6400
        fun validPcm(size: Int): Boolean = size in 2..MAX_INPUT_BYTES && size % 2 == 0
    }
}
