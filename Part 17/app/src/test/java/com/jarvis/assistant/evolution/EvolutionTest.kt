package com.jarvis.assistant.evolution

import org.junit.Assert.*
import org.junit.Test

class EvolutionTest {
    @Test fun retentionAndDamagedRecords() {
        val history = "broken\n69,CHAT,OK\n70,VOICE,ERROR\n101,DEVICE,OK\n100,BAD,OK"
        assertEquals(listOf(Signal(70, Area.VOICE, Outcome.ERROR)), Evolution.recent(history, 99))
        val raw = (1..405).joinToString("\n") { Signal(100, Area.MATH, Outcome.OK).encode() }
        assertEquals(400, Evolution.recent(raw, 100).size)
    }
    @Test fun noRawText() {
        val input = "వాతావరణం private 123456"
        val signal = Signal(1, Area.topic(input), Outcome.UNANSWERED)
        assertEquals("1,WEATHER,UNANSWERED", signal.encode())
        assertFalse(Summary(listOf(signal)).report.contains("123456"))
        assertEquals(Area.PLUGIN, Area.tool("plugin_private_123"))
        assertNull(Area.tool("unknown"))
    }
    @Test fun repeatedIssueRequiresSameAreaAndOutcome() {
        val timeout = Signal(1, Area.SEARCH, Outcome.TIMEOUT)
        val sample = listOf(timeout, timeout, timeout.copy(area = Area.CHAT), timeout.copy(outcome = Outcome.UNANSWERED))
        assertFalse(Summary(sample).actionable)
        val s = Summary(sample + timeout)
        assertTrue(s.actionable)
        assertEquals(4, s.errors)
        assertEquals(1, s.missed)
        assertEquals(Area.SEARCH, s.focus)
        assertTrue(s.request.contains("web search"))
    }
    @Test fun successfulUsageDoesNotSuggestRepair() {
        assertNull(Summary(emptyList()).focus)
        val s = Summary(List(8) { Signal(5, Area.VISION, Outcome.OK) })
        assertEquals(Area.VISION, s.top)
        assertFalse(s.actionable)
    }
}
