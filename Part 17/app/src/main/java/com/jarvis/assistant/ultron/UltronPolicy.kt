package com.jarvis.assistant.ultron

import java.text.Normalizer
import java.util.Locale

internal object UltronPolicy {
    private val whitespace = Regex("""[\s\p{Z}]+""")
    private fun key(raw: String) = Normalizer.normalize(raw, Normalizer.Form.NFC)
        .replace(whitespace," ").trim().lowercase(Locale.ROOT)
    fun sameLabel(a: String,b: String) = key(a).let { it.isNotEmpty() && it == key(b) }
    fun canRetry(method: String, code: Int, attempts: Int) =
        method == "GET" && attempts == 1 && code in setOf(408,502,503,504)
    fun replan(steps: List<String>, index: Int, replacement: String): List<String>? {
        val tail = replacement.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (index !in steps.indices || tail.isEmpty() || index + tail.size > 8 ||
            tail.any { it.length > 240 } || sameLabel(tail.first(),steps[index])) return null
        return steps.take(index) + tail
    }
    fun percentile(samples: List<Long>, p: Int): Long? {
        if (samples.isEmpty()) return null
        return samples.sorted()[(samples.size * p.coerceIn(1,100) - 1) / 100]
    }
}
