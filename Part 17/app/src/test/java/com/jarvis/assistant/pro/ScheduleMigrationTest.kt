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
}
