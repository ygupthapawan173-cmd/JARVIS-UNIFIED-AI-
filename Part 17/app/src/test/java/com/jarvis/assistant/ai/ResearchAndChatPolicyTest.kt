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
}
