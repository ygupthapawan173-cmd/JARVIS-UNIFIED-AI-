package com.jarvis.assistant.evolution

import com.jarvis.assistant.ai.SourceCorroboration
import com.jarvis.assistant.data.memory.MemoryRank
import com.jarvis.assistant.google.GooglePolicy
import com.jarvis.assistant.pro.PluginManager
import com.jarvis.assistant.pro.PluginPolicy
import org.junit.Assert.*
import org.junit.Test

class FullUpgradeTest {
    @Test fun googleIsNotConnectedWithoutAToken() {
        assertFalse(GooglePolicy.usable("", 0L, 1L))
        assertFalse(GooglePolicy.usable("token", 1_000L, 1_000L))
        assertFalse(GooglePolicy.usable("token", 50_000L, 1_000L))
        assertTrue(GooglePolicy.usable("token", 120_000L, 1_000L))
        assertTrue(GooglePolicy.setupInstructions().contains(GooglePolicy.SHA1))
        assertTrue(GooglePolicy.needsConfirm("gmail_trash"))
        assertFalse(GooglePolicy.needsConfirm("gmail_search"))
    }

    @Test fun googleParsesMailCalendarAndDrive() {
        val mail = GooglePolicy.messageLine("""{"snippet":"hello","payload":{"headers":[{"name":"From","value":"a@b.c"},{"name":"Subject","value":"Hi"}]}}""")
        assertTrue(mail.contains("a@b.c") && mail.contains("Hi"))
        val day = GooglePolicy.calendarLines("""{"items":[{"summary":"Standup","start":{"dateTime":"2026-12-24T09:00:00"}}]}""")
        assertEquals("2026-12-24T09:00:00 Standup", day.single())
        val files = GooglePolicy.driveLines("""{"files":[{"id":"1","name":"notes"}]}""")
        assertEquals("notes (1)", files.single())
        assertTrue(GooglePolicy.driveQuery("a'b").contains("\\'"))
    }

    @Test fun interruptedPlanResumesAndDoesNotDuplicate() {
        val (first, duplicate) = TaskLedger.start(null, "Send the note", listOf("Open", "Send"), "a")
        assertFalse(duplicate)
        assertEquals("Open", TaskLedger.pending(first))
        val restored = TaskLedger.decode(TaskLedger.encode(first))
        assertEquals("Open", TaskLedger.pending(restored))
        val (again, second) = TaskLedger.start(restored, "send   the note", listOf("Other"), "b")
        assertTrue(second)
        assertEquals(first.id, again.id)
        val next = TaskLedger.advance(first, true)
        assertEquals("Send", TaskLedger.pending(next))
        assertEquals(TaskLedger.FAILED, TaskLedger.advance(next, false).status)
        assertEquals(TaskLedger.CANCELLED, TaskLedger.cancel(first)?.status)
        assertTrue(TaskLedger.isCancel("పని ఆపు"))
        val paused = TaskLedger.pauseForScreen(first)
        assertEquals(TaskLedger.PAUSED, paused?.status)
        assertEquals("Open", TaskLedger.pending(paused))
        val (same, stillOne) = TaskLedger.start(paused, "Send the note", listOf("Other"), "c")
        assertTrue(stillOne)
        assertEquals(first.id, same.id)
        assertEquals(TaskLedger.PAUSED, TaskLedger.advance(paused!!, true).status)
        assertEquals(TaskLedger.RUNNING, TaskLedger.resumeAfterScreen(paused)?.status)
        assertEquals(TaskLedger.CANCELLED, TaskLedger.cancel(paused)?.status)
    }

    @Test fun memoryKeepsMatchesAndResearchNeedsTwoSites() {
        val picked = MemoryRank.select("amma birthday", listOf("buy milk", "amma birthday is friday", "office key"), 2)
        assertEquals("amma birthday is friday", picked.first())
        assertEquals(1, SourceCorroboration.domains(listOf("https://a.com/1", "https://www.a.com/2")).size)
        assertTrue(SourceCorroboration.notice(listOf("https://a.com", "https://b.com")).contains("2"))
        assertTrue(SourceCorroboration.notice(listOf("https://a.com/x")).contains("one site"))
    }

    @Test fun pluginDependencyAndVerification() {
        val raw = """{"name":"mail_tool","description":"Read","method":"GET","url":"https://example.com","requires":["gmail_helper"]}"""
        val plugin = PluginManager.parse(raw).first
        assertEquals(listOf("gmail_helper"), plugin?.requires)
        assertEquals("Missing plugin: gmail_helper.", PluginPolicy.missing(listOf("gmail_helper"), emptySet(), emptySet()))
        assertNull(PluginPolicy.missing(listOf("gmail_helper"), setOf("gmail_helper"), setOf("gmail_helper")))
        assertFalse(PluginPolicy.verified(true, ""))
        assertTrue(PluginPolicy.verified(true, "{}"))
    }
}
