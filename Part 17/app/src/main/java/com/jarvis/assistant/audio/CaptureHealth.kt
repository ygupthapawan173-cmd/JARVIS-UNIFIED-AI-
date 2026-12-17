package com.jarvis.assistant.audio

/** Zero reads and exceptions also count as dead capture. A good read resets the failure count. */
internal class CaptureHealth {
    private var failures = 0
    fun needsRestart(bytes: Int): Boolean {
        if (bytes > 0) failures = 0 else failures++
        return failures >= 10
    }
}
