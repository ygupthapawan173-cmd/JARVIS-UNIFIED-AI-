package com.jarvis.assistant.pro

/** Price snapshots only: no implied execution, position, fill or intrabar crossing. */
object QuantLevelState {
    fun valid(direction: String, entry: Double, target: Double, stop: Double): Boolean =
        listOf(entry, target, stop).all { it.isFinite() && it > 0 } &&
            when (direction) {
                "LONG" -> stop < entry && entry < target
                "SHORT" -> target < entry && entry < stop
                else -> false
            }

    fun status(direction: String, entry: Double, target: Double, stop: Double,
               price: Double, at: Long, now: Long): String {
        if (!valid(direction, entry, target, stop) || !price.isFinite() || price <= 0 ||
            at <= 0 || at > now || now - at > 120_000) return "UNVERIFIED / STALE"
        return if (direction == "LONG") when {
            price <= stop -> "AT OR BELOW STOP LEVEL"
            price >= target -> "AT OR ABOVE TARGET LEVEL"
            price >= entry -> "AT OR ABOVE ENTRY LEVEL"
            else -> "BELOW ENTRY LEVEL"
        } else when {
            price >= stop -> "AT OR ABOVE STOP LEVEL"
            price <= target -> "AT OR BELOW TARGET LEVEL"
            price <= entry -> "AT OR BELOW ENTRY LEVEL"
            else -> "ABOVE ENTRY LEVEL"
        }
    }
}
