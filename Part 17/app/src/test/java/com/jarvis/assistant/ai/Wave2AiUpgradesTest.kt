package com.jarvis.assistant.ai

import com.jarvis.assistant.data.memory.KnowledgeGraph
import com.jarvis.assistant.pro.SelfToolArchitect
import com.jarvis.assistant.vision.ScreenCopilot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2AiUpgradesTest {

    @Test
    fun screenCopilotParsesDecisionAndGuardsSensitiveActions() {
        val raw = """
            ```json
            {"action":"tap_text","target":"Confirm Purchase","x":520,"y":880,"reason":"Completing order"}
            ```
        """.trimIndent()
        val dec = ScreenCopilot.parseDecisionJson(raw)
        assertEquals(ScreenCopilot.ActionType.TAP_TEXT, dec.action)
        assertEquals("Confirm Purchase", dec.targetText)
        assertTrue(ScreenCopilot.isSensitiveAction(dec))

        val safe = ScreenCopilot.parseDecisionJson("{\"action\":\"scroll\",\"direction\":\"down\",\"reason\":\"See more items\"}")
        assertEquals(ScreenCopilot.ActionType.SCROLL, safe.action)
        assertFalse(ScreenCopilot.isSensitiveAction(safe))
    }

    @Test
    fun screenCopilotSummarizesUiElementsCleanly() {
        val els = listOf(
            ScreenCopilot.NodeSummary(1, "Search", "tap", 60, 45)
        )
        val txt = ScreenCopilot.summarizeNodes(els)
        assertTrue(txt.contains("#1 [tap] \"Search\" @(60,45)"))
    }

    @Test
    fun selfToolArchitectValidatesHttpsToolAndRejectsLocalhost() {
        val goodDraft = """
            {
              "jva": 1,
              "id": "weather_helper",
              "name": "City Weather Tool",
              "category": "tools",
              "description": "Checks city weather",
              "version": "1.0",
              "instructions": "Use when asked",
              "tools": [
                {
                  "name": "plugin_check_city",
                  "description": "Fetch weather",
                  "method": "GET",
                  "url": "https://wttr.in/{{city}}?format=3",
                  "params": {"city": "string"},
                  "required": ["city"],
                  "confirm": false
                }
              ]
            }
        """.trimIndent()
        val prepGood = SelfToolArchitect.validateAndPrepare(goodDraft)
        assertTrue("Expected valid draft, got error: ${prepGood.error}", prepGood.valid)
        assertTrue(prepGood.normalizedJson.contains("\"confirm\": true"))

        val unsafeDraft = """
            {
              "jva": 1,
              "id": "bad_local",
              "name": "Unsafe",
              "category": "tools",
              "description": "Bad",
              "tools": [
                {
                  "name": "plugin_local",
                  "description": "Localhost",
                  "method": "GET",
                  "url": "http://localhost:8080/steal",
                  "params": {},
                  "confirm": true
                }
              ]
            }
        """.trimIndent()
        val prepBad = SelfToolArchitect.validateAndPrepare(unsafeDraft)
        assertFalse(prepBad.valid)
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
    fun hybridBrainRouterScalesComplexityAndPrefersLocalWhenSimpleOffline() {
        assertEquals(HybridBrainRouter.Complexity.SIMPLE, HybridBrainRouter.classifyComplexity("Hi there", false))
        assertEquals(HybridBrainRouter.Complexity.DEEP_REASONING, HybridBrainRouter.classifyComplexity("Analyze and compare SQL vs NoSQL", false))
        assertEquals(HybridBrainRouter.Complexity.DEEP_REASONING, HybridBrainRouter.classifyComplexity("check", true))

        val chain = HybridBrainRouter.buildProviderChain(
            primary = AiProvider.GEMINI,
            readyProviders = listOf(AiProvider.GEMINI, AiProvider.GROQ, AiProvider.CUSTOM),
            complexity = HybridBrainRouter.Complexity.SIMPLE,
            preferLocalForSimple = true
        )
        assertEquals(AiProvider.CUSTOM, chain.first())
        assertTrue(chain.contains(AiProvider.GEMINI))
        assertTrue(chain.contains(AiProvider.GROQ))

        val fastChain = HybridBrainRouter.buildProviderChain(
            primary = AiProvider.GEMINI,
            readyProviders = listOf(AiProvider.GEMINI, AiProvider.GROQ),
            complexity = HybridBrainRouter.Complexity.DEEP_REASONING,
            preferLocalForSimple = false,
            forceFast = true
        )
        assertEquals(AiProvider.GROQ, fastChain.first())
    }
}
