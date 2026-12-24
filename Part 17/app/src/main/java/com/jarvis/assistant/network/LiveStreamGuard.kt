package com.jarvis.assistant.network

import org.json.JSONObject

/** Input and output transcripts must be requested separately from streaming PCM. */
internal object LiveStreamGuard {
    fun requestTranscripts(setup: JSONObject, spokenLanguage: String = "Auto") {
        setup.put("inputAudioTranscription", JSONObject().apply {
            put("languageCodes", org.json.JSONArray().apply {
                inputLanguageCodes(spokenLanguage).forEach { put(it) }
            })
            put("customVocabulary", org.json.JSONArray().apply {
                TELUGU_COMMAND_HINTS.forEach { put(it) }
            })
        })
        setup.put("outputAudioTranscription", JSONObject())
    }

    /** Bias the recognizer without locking Auto users into one reply language. */
    fun inputLanguageCodes(language: String): List<String> = when (language.trim().lowercase()) {
        "hindi", "hinglish" -> listOf("hi-IN", "en-IN")
        "tamil" -> listOf("ta-IN", "en-IN")
        "kannada" -> listOf("kn-IN", "en-IN")
        "malayalam" -> listOf("ml-IN", "en-IN")
        "bengali" -> listOf("bn-IN", "en-IN")
        "marathi" -> listOf("mr-IN", "en-IN")
        "english" -> listOf("en-IN", "te-IN")
        else -> listOf("te-IN", "en-IN")
    }

    fun outputLanguageCode(language: String): String? = when (language.trim().lowercase()) {
        "telugu" -> "te-IN"
        "hindi" -> "hi-IN"
        "tamil" -> "ta-IN"
        "kannada" -> "kn-IN"
        "malayalam" -> "ml-IN"
        "bengali" -> "bn-IN"
        "marathi" -> "mr-IN"
        "english" -> "en-IN"
        else -> null
    }

    private val TELUGU_COMMAND_HINTS = listOf(
        "జార్విస్", "వాల్యూమ్", "బ్రైట్‌నెస్", "యూట్యూబ్", "వాట్సాప్", "టార్చ్",
        "పెంచు", "తగ్గించు", "ఓపెన్ చెయ్", "ఆన్ చెయ్", "ఆఫ్ చెయ్", "వెనక్కి వెళ్ళు",
        "స్క్రోల్", "ఆగు", "పాట ప్లే చెయ్", "volume penchu", "volume tagginchu"
    )

    /** Preserve every PCM byte, including a partial sample; align only at PlaybackQueue. */
    fun decodePcmChunk(encoded: String): ByteArray? {
        if (encoded.isBlank()) return null
        val clean = if (encoded.any(Char::isWhitespace)) encoded.filterNot(Char::isWhitespace) else encoded
        return try {
            java.util.Base64.getDecoder().decode(clean).takeIf { it.isNotEmpty() }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** Use the same provider backoff as REST; a 503 must not reconnect in a tight loop. */
    fun retryCooldownMs(httpCode: Int, quota: Boolean, retryAfter: String?, body: String?): Long? =
        com.jarvis.assistant.util.GeminiRest.retryDelayMs(
            if (quota) 429 else httpCode, retryAfter, body.orEmpty()
        ).takeIf { it > 0L }

    // Transcripts may arrive as deltas, or repeat an already received prefix.
    fun append(buffer: StringBuilder, part: String, keepRepeatedPhrases: Boolean = false) {
        if (part.isBlank()) return
        val text = part.trim()
        val before = buffer.toString()
        val fullPhrase = keepRepeatedPhrases && text.length >= 15 && word.findAll(text).take(4).count() == 4
        // Final transcription can repeat the complete interim text with punctuation.
        val boundary = text.getOrNull(before.length)
        if ((!fullPhrase || text != before) && before.isNotEmpty() && text.startsWith(before) &&
            (boundary == null || boundary.isWhitespace() || boundary in ".,!?;:।…")) {
            buffer.setLength(0)
            buffer.append(text)
            return
        }
        if (!fullPhrase && text.length >= 12 && before.endsWith(text) && before.getOrNull(before.length - text.length - 1)?.isWhitespace() == true) return
        if (before.isNotEmpty() && text.first().isLetterOrDigit()) buffer.append(' ')
        buffer.append(text)
    }

    // A multi-word phrase repeated three consecutive times is strong evidence of a loop.
    // Compare only a bounded tail and retain Telugu combining marks.
    private val word = Regex("""[\p{L}\p{M}\p{N}]+""")
    fun repeatedTailStart(text: String): Int? {
        val start = (text.length - 2048).coerceAtLeast(0)
        val words = word.findAll(text.substring(start)).toList().takeLast(96)
        for (n in 4..(words.size / 3)) {
            val first = words.size - 3 * n
            if (words[first + n - 1].range.last - words[first].range.first < 14) continue
            if ((0 until 2 * n).all { words[first + it].value.equals(words[first + n + it].value, true) }) {
                return start + words[first + n].range.first
            }
        }
        return null
    }
}

/** A duplicate function call may appear in both envelope styles. IDs are scoped to the socket. */
internal class LiveToolCalls {
    private val seen = linkedSetOf<String>()

    @Synchronized fun reset() = seen.clear()

    @Synchronized fun accept(id: String): Boolean {
        if (id.isBlank()) return true
        if (!seen.add(id)) return false
        if (seen.size > 256) seen.remove(seen.first())
        return true
    }
}
