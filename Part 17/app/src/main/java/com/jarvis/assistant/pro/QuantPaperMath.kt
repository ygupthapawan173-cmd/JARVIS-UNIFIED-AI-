package com.jarvis.assistant.pro

/** Hypothetical mark-to-market only. Does not imply entry execution or position ownership. */
object QuantPaperMath {
    fun percent(direction: String, reference: Double, quote: Double): Double? {
        if (direction !in setOf("LONG", "SHORT") || !reference.isFinite() || reference <= 0 ||
            !quote.isFinite() || quote <= 0) return null
        val value = (quote / reference - 1.0) * 100.0 * if (direction == "LONG") 1.0 else -1.0
        return value.takeIf { it.isFinite() }
    }
    fun fresh(quoteAt: Long, createdAt: Long, now: Long): Boolean =
        quoteAt > 0L && quoteAt >= createdAt && quoteAt <= now && now-quoteAt <= 120_000L

    fun thresholdState(value: String): Boolean = value.contains("TARGET LEVEL") || value.contains("STOP LEVEL") ||
        value.startsWith("AT OR ABOVE ENTRY") || value.startsWith("AT OR BELOW ENTRY")
}
