package com.jarvis.assistant.ai

import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.data.repository.ChatRecoveryPolicy
import org.junit.Assert.*
import org.junit.Test

class ResearchAndChatPolicyTest {
    @Test fun queriesAreUniqueAndBounded() {
        assertEquals(listOf("today gold rate India", "నేటి బంగారం ధర", "current silver price"),
            ResearchInputPolicy.queries("1. today gold rate India\n2) TODAY  GOLD RATE INDIA\n- నేటి బంగారం ధర\n* current silver price\nextra query", "unused"))
        assertEquals(listOf("fallback question"), ResearchInputPolicy.queries("1.\n-", "fallback question"))
        assertTrue(ResearchInputPolicy.queries(null, " ").isEmpty())
        assertEquals(120, ResearchInputPolicy.queries(null, "x".repeat(200)).single().length)
    }

    @Test fun evidenceRequiresSourcesAndNoError() {
        assertTrue(ResearchInputPolicy.hasEvidence("answer", listOf(1), null))
        assertFalse(ResearchInputPolicy.hasEvidence("answer", emptyList(), null))
        assertFalse(ResearchInputPolicy.hasEvidence("answer", listOf(1), "unavailable"))
        assertFalse(ResearchInputPolicy.hasEvidence(" ", listOf(1), null))
        val text = ResearchInputPolicy.appendSources("Answer already says Sources", listOf("[1] Actual - https://example.com"), "2026-12-19T00:00:00Z")
        assertTrue(text.endsWith("[1] Actual - https://example.com"))
        assertTrue(text.contains("retrieved 2026-12-19T00:00:00Z"))
    }

    @Test fun attachmentDefaultsRespectFileType() {
        assertEquals("Summarize this PDF and list its key points.", ChatInputPolicy.prompt("", true))
        assertEquals("Describe this picture.", ChatInputPolicy.prompt("", false))
        assertEquals("Extract the dates", ChatInputPolicy.prompt("Extract the dates", true))
    }

    @Test fun cancellationsOnlyReplaceTheMatchingPendingTurn() {
        val pending = ChatTurn(id = "p", userTranscript = "first", jarvisResponse = ChatEngine.THINKING)
        val other = ChatTurn(id = "q", userTranscript = "second", jarvisResponse = ChatEngine.THINKING)
        val complete = ChatTurn(id = "done", userTranscript = "third", jarvisResponse = "answer")
        val all = listOf(pending, other, complete)
        val next = ChatRecoveryPolicy.failPending(all, "p", "cancelled")
        assertEquals("cancelled", next[0].jarvisResponse)
        assertEquals(other, next[1])
        assertEquals(complete, next[2])
        assertEquals(next, ChatRecoveryPolicy.failPending(next, "p", "late failure"))
        assertEquals(all, ChatRecoveryPolicy.failPending(all, "done", "late failure"))
        assertEquals(emptyList<ChatTurn>(), ChatRecoveryPolicy.failPending(emptyList(), "p", "late failure"))
    }

    @Test fun pendingHistoryRecoversWithoutChangingCompletedTurns() {
        val pending = ChatTurn(id = "pending", userTranscript = "hello", jarvisResponse = ChatEngine.THINKING, timestamp = 1)
        val completed = ChatTurn(id = "done", userTranscript = "hi", jarvisResponse = "answer", timestamp = 2)
        val recovered = ChatRecoveryPolicy.recover(listOf(pending, completed))
        assertEquals("pending", recovered[0].id)
        assertEquals(1L, recovered[0].timestamp)
        assertTrue(recovered[0].jarvisResponse.startsWith("\u26A0"))
        assertEquals(completed, recovered[1])
        assertEquals(recovered, ChatRecoveryPolicy.recover(recovered))
        assertEquals(100, ChatRecoveryPolicy.recover(List(101) { completed.copy(id = it.toString()) }).size)
    }

    @Test fun researchSourceLimitNeverPartiallyRegistersANote() {
        val retained = linkedMapOf("u1" to "first", "u2" to "second")
        assertEquals(listOf(2, 3), ResearchSourceBudget.register(retained, linkedMapOf("u2" to "duplicate", "u3" to "third"), 3))
        assertEquals("second", retained["u2"])
        val snapshot = LinkedHashMap(retained)
        assertNull(ResearchSourceBudget.register(retained, linkedMapOf("u2" to "second", "u4" to "fourth"), 3))
        assertEquals(snapshot, retained)
        assertNull(ResearchSourceBudget.register(retained, linkedMapOf(" " to "invalid"), 3))
        assertEquals(snapshot, retained)
        assertEquals(listOf(1, 3), ResearchSourceBudget.register(retained, linkedMapOf("u3" to "third", "u1" to "first"), 3))
        assertNull(ResearchSourceBudget.register(retained, emptyMap(), 3))
        assertEquals(snapshot, retained)
    }
}
