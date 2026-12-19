package com.jarvis.assistant.routine

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class RoutineTimingTest {
    private val india = ZoneId.of("Asia/Kolkata")
    private val saturday = Routine("a", "reminder", "Water", setOf(7), 1380, 120, "", "", 30, true)
    private val sleep = saturday.copy(kind = "silent", mode = "silent")
    private fun at(text: String, zone: ZoneId = india) =
        LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun next(text: String, r: Routine = saturday) = RoutineTiming.nextReminder(r, at(text), india)

    @Test fun overnightRemindersBelongToStartDayAcrossWeekBoundary() {
        assertEquals(at("2026-12-19T23:00"), next("2026-12-19T22:59"))
        assertEquals(at("2026-12-20T00:00"), next("2026-12-19T23:30"))
        assertEquals(at("2026-12-20T00:30"), next("2026-12-20T00:01"))
        assertEquals(at("2026-12-20T02:00"), next("2026-12-20T01:59"))
        assertEquals(at("2026-12-26T23:00"), next("2026-12-20T02:00"))
    }

    @Test fun oneShotAndSameDayIntervalsNeverReplayTheCurrentMinute() {
        assertEquals(at("2026-12-26T23:00"), next("2026-12-19T23:00", saturday.copy(everyMin = 0)))
        val daytime = saturday.copy(start = 480, end = 600, everyMin = 60)
        assertEquals(at("2026-12-19T09:00"), next("2026-12-19T08:00", daytime))
        assertEquals(at("2026-12-26T08:00"), next("2026-12-19T10:00", daytime))
        assertNull(next("2026-12-19T08:00", daytime.copy(enabled = false)))
        assertNull(next("2026-12-19T08:00", daytime.copy(days = emptySet())))
    }

    @Test fun disablingDeletingOrEndingAnOverlappingRuleSelectsTheRemainingWindow() {
        val other = sleep.copy(id = "b", days = setOf(1), start = 0, end = 60, mode = "vibrate")
        val now = at("2026-12-20T00:30")
        fun active(vararg rules: Routine) = RoutineTiming.activeSilent(rules.toList(), now, india)
        assertEquals(other, active(sleep, other))
        assertEquals(sleep, active(sleep, other.copy(enabled = false)))
        assertEquals(sleep, active(sleep))
        assertNull(active())
        assertNull(active(sleep.copy(enabled = false), saturday))
        assertEquals(sleep, RoutineTiming.activeSilent(listOf(sleep, other), at("2026-12-20T01:00"), india))
        assertNull(RoutineTiming.activeSilent(listOf(sleep), at("2026-12-20T02:00"), india))
    }

    @Test fun clockChangeSkipsNonexistentTimeAndAvoidsRepeatedHour() {
        val zone = ZoneId.of("America/New_York")
        val r = saturday.copy(days = setOf(1), start = 60, end = 240)
        fun nextLocal(text: String) = RoutineTiming.nextReminder(r, at(text, zone), zone)
        assertEquals(at("2026-03-08T03:00", zone), nextLocal("2026-03-08T01:30"))
        assertEquals(at("2026-11-01T02:00", zone), nextLocal("2026-11-01T01:30"))
    }
}
