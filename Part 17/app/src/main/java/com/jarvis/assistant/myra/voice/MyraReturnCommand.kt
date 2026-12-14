package com.jarvis.assistant.myra.voice

import java.util.Locale

/**
 * Input transcription completion is independent of model turn completion.
 * Only a complete exact command requests standby; never start another microphone here.
 * Missing provider final flags, long text, and output transcripts cannot trigger a switch.
 */
internal class MyraReturnCommand {
    private val buffer = StringBuilder()
    private var overflow = false

    fun accept(input: Boolean, text: String, finished: Boolean): Boolean {
        if (!input) return false
        if (!overflow) {
            if (text.length > MAX_LENGTH - buffer.length) overflow = true
            else buffer.append(text)
        }
        if (!finished) return false
        val matched = !overflow && buffer.toString().trim().lowercase(Locale.ROOT)
            .replace(Regex("[.!?]+$"), "").trim().replace(Regex("\\s+"), " ") in COMMANDS
        buffer.clear()
        overflow = false
        return matched
    }

    companion object {
        private const val MAX_LENGTH = 160
        private val COMMANDS = setOf("hey jarvis", "switch to jarvis", "return to jarvis", "stop myra")
    }
}
