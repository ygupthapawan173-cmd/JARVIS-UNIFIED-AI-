package com.jarvis.assistant.automation.phone

import kotlin.math.roundToInt

/** Report only the level Android actually accepted, including coarse volume steps. */
internal object MediaVolumeControl {
    fun apply(
        maximum: Int,
        read: () -> Int,
        write: (Int) -> Unit,
        target: (Int, Int) -> Int
    ): String {
        if (maximum <= 0) return "Media volume unavailable."
        val before = read()
        val requested = target(maximum, before).coerceIn(0, maximum)
        if (requested != before) write(requested)
        val actual = read()
        if (actual != requested) return "Could not verify the requested media volume."
        if (actual == 0) return "Media volume muted."
        val percent = (actual * 100.0 / maximum).roundToInt()
        return "Volume set to $percent percent."
    }
}
