package com.jarvis.assistant.routine

import java.time.Instant
import java.time.ZoneId

/**
 * Part 14: time rules.
 *  kind "silent"  : between start and end the phone goes Silent / Vibrate / Do-not-disturb on the chosen days (school, office, sleep, class ...)
 *  kind "reminder": a notification at start; with every > 0 it repeats every N minutes until "until" (water, medicine, stretch ...)
 */
data class Routine(
    val id: String,
    val kind: String,
    val name: String,
    val days: Set<Int>,          // java.util.Calendar.SUNDAY (1) .. SATURDAY (7)
    val start: Int,              // minutes after midnight
    val end: Int,                // silent: end minute; reminder: "until" minute (ignored when every == 0)
    val mode: String,            // silent: "silent" | "vibrate" | "dnd"
    val message: String,         // reminder text
    val everyMin: Int,           // reminder repeat interval, 0 = once a day
    val enabled: Boolean
)

internal object RoutineTiming {
    // Calendar numbering starts with Sunday = 1. The selected day owns the entire window.
    private fun day(isoDay: Int) = isoDay % 7 + 1

    fun nextReminder(r: Routine, after: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (!r.enabled || r.kind != "reminder" || r.days.isEmpty() || r.start !in 0..1439) return null
        val today = Instant.ofEpochMilli(after).atZone(zone).toLocalDate()
        val repeating = r.everyMin > 0 && r.end in 0..1439
        val overnight = repeating && r.end < r.start
        val end = if (!repeating) r.start else if (overnight) r.end + 1440 else r.end
        val step = if (repeating) r.everyMin else 1
        for (offset in (if (overnight) -1 else 0)..7) {
            val date = today.plusDays(offset.toLong())
            if (day(date.dayOfWeek.value) !in r.days) continue
            for (minute in r.start..end step step) {
                val local = date.atStartOfDay().plusMinutes(minute.toLong())
                val instant = local.atZone(zone)
                // Skip nonexistent wall times during a clock change instead of firing twice.
                if (instant.toLocalDateTime() != local) continue
                val time = instant.toInstant().toEpochMilli()
                if (time > after) return time
            }
        }
        return null
    }

    fun activeSilent(items: List<Routine>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Routine? {
        val local = Instant.ofEpochMilli(now).atZone(zone)
        val minute = local.hour * 60 + local.minute
        val today = day(local.dayOfWeek.value)
        val yesterday = day(local.minusDays(1).dayOfWeek.value)
        // Keep the existing last-matching-rule priority, including overlapping windows.
        return items.lastOrNull { r ->
            if (!r.enabled || r.kind != "silent") false
            else if (r.end > r.start) today in r.days && minute in r.start until r.end
            else (today in r.days && minute >= r.start) || (yesterday in r.days && minute < r.end)
        }
    }
}
