package com.jarvis.assistant.background

/** Keep the platform fallbacks, but never run the microphone after a denied start. */
internal object ForegroundStart {
    fun promote(typed: Boolean, combined: () -> Unit, microphone: () -> Unit, standard: () -> Unit): Boolean {
        if (typed && (accepted(combined) || accepted(microphone))) return true
        return accepted(standard)
    }

    private fun accepted(start: () -> Unit): Boolean = try {
        start()
        true
    } catch (_: RuntimeException) {
        false
    }
}
