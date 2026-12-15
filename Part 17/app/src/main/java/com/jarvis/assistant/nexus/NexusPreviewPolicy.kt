package com.jarvis.assistant.nexus

/** Advisory policy only; no screen capture, cross-app execution or network access. */
object NexusPreviewPolicy {
    enum class Mode { AVAILABLE, POWER_SAVER, LOW_BATTERY, THERMAL_LIMIT, LOCKED, BACKGROUND }
    fun evaluate(
        foreground: Boolean,
        unlocked: Boolean,
        powerSaver: Boolean,
        batteryPercent: Int?,
        thermalSevere: Boolean
    ): Mode = when {
        !unlocked -> Mode.LOCKED
        !foreground -> Mode.BACKGROUND
        thermalSevere -> Mode.THERMAL_LIMIT
        powerSaver -> Mode.POWER_SAVER
        batteryPercent != null && batteryPercent in 0..15 -> Mode.LOW_BATTERY
        else -> Mode.AVAILABLE
    }
}
