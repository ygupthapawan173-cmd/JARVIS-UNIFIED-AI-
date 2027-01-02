package com.jarvis.assistant.pro

import org.junit.Assert.*
import org.junit.Test

class ScheduleDeliveryTest {
    private val task = ScheduledItem("demo", "task", "check the status", 1000L, "none")

    @Test fun duplicateAlarmAndBothActivityIntentsDispatchOnce() {
        val rows = mutableListOf(task)
        val ticket = ScheduleDelivery.fire(rows, task.id, task.atMillis, 1001L)!!.due
        assertNull(ScheduleDelivery.fire(rows, task.id, task.atMillis, 1002L))
        assertNull(ScheduleDelivery.fire(rows, ticket.id, null, 1002L))
        assertNull(ScheduleDelivery.claim(rows, task.text))
        assertNull(ScheduleDelivery.claim(rows, task.id))
        assertEquals(ticket, ScheduleDelivery.claim(rows, ticket.id))
        assertNull(ScheduleDelivery.claim(rows, ticket.id))
        assertTrue(rows.isEmpty())
    }

    @Test fun failedDispatchHasAnIndependentManualRetry() {
        val rows = mutableListOf(task)
        val first = ScheduleDelivery.fire(rows, task.id, 1000L, 1000L)!!.due
        val retry = ScheduleDelivery.retry(ScheduleDelivery.claim(rows, first.id)!!)
        rows.add(retry)
        assertNull(ScheduleDelivery.claim(rows, first.id))
        assertTrue(ScheduleDelivery.belongsTo(retry, task.id))
        assertEquals(first.text, ScheduleDelivery.claim(rows, retry.id)!!.text)
        assertNull(ScheduleDelivery.claim(rows, retry.id))
    }

    @Test fun staleBroadcastCannotConsumeNextRepeat() {
        for (repeat in listOf("daily", "weekly")) {
            val rows = mutableListOf(task.copy(repeat = repeat))
            val first = ScheduleDelivery.fire(rows, task.id, task.atMillis, 1001L)!!
            val next = first.next!!
            assertTrue(next.atMillis > 1001L)
            assertNull(ScheduleDelivery.fire(rows, task.id, null, 1002L))
            assertNull(ScheduleDelivery.fire(rows, task.id, task.atMillis, next.atMillis))
            val second = ScheduleDelivery.fire(rows, task.id, next.atMillis, next.atMillis)!!
            assertNotEquals(first.due.id, second.due.id)
            assertTrue(ScheduleDelivery.belongsTo(first.due, task.id))
            assertTrue(ScheduleDelivery.belongsTo(second.due, task.id))
            assertFalse(ScheduleDelivery.belongsTo(first.due, "dem"))
        }
    }

    @Test fun legacyAlarmWithoutTimestampMustBeDue() {
        val rows = mutableListOf(task)
        assertNull(ScheduleDelivery.fire(rows, task.id, null, 999L))
        assertNotNull(ScheduleDelivery.fire(rows, task.id, null, 2000L))
    }

    @Test fun reminderNeverBecomesAnExecutableTask() {
        val reminder = task.copy(type = "reminder")
        val rows = mutableListOf(reminder)
        assertEquals(reminder, ScheduleDelivery.fire(rows, task.id, null, 1100L)!!.due)
        assertTrue(rows.isEmpty())
        assertNull(ScheduleDelivery.claim(rows, task.id))
    }

    @Test fun cancellationAndProcessRestartPreserveIdentity() {
        val rows = mutableListOf(task, task.copy(id = "other"))
        val a = ScheduleDelivery.fire(rows, task.id, null, 1001L)!!.due
        val b = ScheduleDelivery.fire(rows, "other", null, 1001L)!!.due
        assertNotEquals(a.id, b.id)
        rows.removeAll { ScheduleDelivery.belongsTo(it, task.id) }
        val restored = rows.map { it.copy() }.toMutableList()
        assertNull(ScheduleDelivery.claim(restored, a.id))
        assertEquals(b, ScheduleDelivery.claim(restored, b.id))
    }
}
