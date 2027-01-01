package com.jarvis.assistant.ai

import com.jarvis.assistant.data.memory.KnowledgeGraph
import com.jarvis.assistant.vision.ReplayScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2AiUpgradesTest {

    @Test
    fun replayRejectsPrivateControls() {
        assertTrue(ReplayScreen.risky("Confirm Purchase"))
        assertTrue(ReplayScreen.risky("OTP"))
        assertFalse(ReplayScreen.risky("Search"))
    }

    @Test
    fun removedToolIsNotAvailable() {
        for (tool in listOf("screen_copilot","war_room","synthesize_tool","code_run_js","qox_open_terminal","qox_backend_report","native_development"))
            assertFalse(com.jarvis.assistant.pro.ProTools.handles(tool))
        for (tool in listOf("schedule_task","schedule_reminder","list_scheduled","cancel_scheduled","run_goal"))
            assertTrue(com.jarvis.assistant.pro.ProTools.handles(tool))
    }

    @Test
    fun knowledgeGraphExtractsDeduplicatesAndUpdatesFacts() {
        val e1 = KnowledgeGraph.extractTriples("I work at Infosys and my favorite coffee is espresso", 100L)
        val e2 = KnowledgeGraph.extractTriples("I work at Google and Ramu is my best friend", 200L)
        val merged = KnowledgeGraph.mergeEdges(e1, e2)

        val workEdges = merged.filter { it.subject == "User" && it.relation == "work_at" }
        assertEquals(1, workEdges.size)
        assertEquals("Google", workEdges.first().obj)

        val hits = KnowledgeGraph.searchEdges(merged, "Ramu")
        assertTrue(hits.any { it.subject == "Ramu" && it.obj == "best_friend" })

        val roundTrip = KnowledgeGraph.deserialize(KnowledgeGraph.serialize(merged))
        assertEquals(merged.size, roundTrip.size)
    }

    @Test
    fun geminiScalesComplexity() {
        assertEquals(HybridBrainRouter.Complexity.SIMPLE, HybridBrainRouter.classifyComplexity("Hi there", false))
        assertEquals(HybridBrainRouter.Complexity.DEEP_REASONING, HybridBrainRouter.classifyComplexity("Analyze and compare SQL vs NoSQL", false))
        assertEquals(HybridBrainRouter.Complexity.DEEP_REASONING, HybridBrainRouter.classifyComplexity("check", true))

    }
}
