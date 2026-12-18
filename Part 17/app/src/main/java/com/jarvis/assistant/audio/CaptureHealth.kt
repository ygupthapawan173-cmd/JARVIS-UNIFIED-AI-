package com.jarvis.assistant.audio

/** One retry budget per capture session, restored by a second of uninterrupted PCM16. */
internal class CaptureHealth(private val stableBytes: Int = 32_000) {
    private var failures = 0
    private var attempts = 0
    private var goodBytes = 0

    fun needsRestart(bytes: Int, deadObject: Boolean = false): Boolean {
        if (bytes > 0) {
            failures = 0
            if (attempts > 0) {
                goodBytes += bytes
                if (goodBytes >= stableBytes) {
                    attempts = 0
                    goodBytes = 0
                }
            }
            return false
        }
        goodBytes = 0
        // A dead AudioRecord cannot recover on the next read.
        if (!deadObject && ++failures < 10) return false
        failures = 0
        return true
    }

    fun nextRetryDelayMs(): Long? {
        if (attempts >= 3) return null
        return 200L * ++attempts
    }
}
