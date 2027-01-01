package com.jarvis.assistant.pro

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleMigrationTest {
    private fun entry() = JSONObject().put("id","abc").put("type","task").put("text","check")
        .put("at",1234L).put("repeat","daily")

    @Test fun retiredScopeDoesNotGrantNewAccess() {
        val item = ScheduleStore.decode(entry().put("route", "legacy"))
        assertEquals(ScheduledItem("abc", "reminder", "check", 1234L, "daily"), item)
    }

    @Test fun localTasksKeepTheirRoute() {
        assertEquals("task", ScheduleStore.decode(entry()).type)
        assertEquals("task", ScheduleStore.decode(entry().put("route","")).type)
    }

    @Test fun remindersStayReminders() {
        assertEquals("reminder", ScheduleStore.decode(entry().put("type","reminder")).type)
    }

    @Test fun mergedListIncludesLegacyAndRepeatingRemindersOnlyOnce() {
        val routine = com.jarvis.assistant.routine.Routine("once_old", "reminder", "Old",
            (1..7).toSet(), 60, 0, "", "medicine", 0, true)
        val task = ScheduledItem("once_old","task","search",100L,"none")
        val rows = ScheduleDirectory.merge(listOf(task),listOf(routine, routine.copy(id="daily"),
            routine.copy(id="off",enabled=false),routine.copy(id="quiet",kind="silent")),0L)
        assertEquals(3,rows.size)
        assertEquals(null,rows.first().routine)
        assertEquals("none",rows.single { it.routine == routine }.item.repeat)
        assertEquals("routine",rows.single { it.item.id == "daily" }.item.repeat)
    }
}
