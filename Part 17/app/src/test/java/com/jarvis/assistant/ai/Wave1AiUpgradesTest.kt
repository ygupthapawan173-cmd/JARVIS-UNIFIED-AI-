package com.jarvis.assistant.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave1AiUpgradesTest {

    @Test
    fun goalEngineParsesJsonPlanInsideFencesAndCapsAtSixSteps() {
        val raw = """
            ```json
            [
              {"title":"Check calendar","tool":"daily_briefing","args":{},"approval":false},
              {"title":"Search price","tool":"web_search","args":{"query":"gold rate hyderabad"}},
              {"title":"Set reminder","tool":"schedule_reminder","args":{"text":"Buy gold","minutes_from_now":20}},
              {"title":"Summarize","tool":"reason","args":{}},
              {"title":"Step 5","tool":"reason"},
              {"title":"Step 6","tool":"reason"},
              {"title":"Step 7 overflow","tool":"reason"}
            ]
            ```
        """.trimIndent()
        val steps = GoalEngine.parsePlanJson(raw, "Check gold and remind me")
        assertEquals(6, steps.size)
        assertEquals("daily_briefing", steps[0].toolName)
        assertFalse(steps[0].requiresApproval)
        assertTrue("Mutating reminder step must require SecurityGate approval", steps[2].requiresApproval)
    }

    @Test
    fun goalEngineFallsBackOnInvalidJson() {
        val steps = GoalEngine.parsePlanJson("Sorry I cannot output JSON", "Plan my trip")
        assertEquals(3, steps.size)
        assertEquals("semantic_memory_search", steps[0].toolName)
        assertEquals("web_search", steps[1].toolName)
        assertEquals("reason", steps[2].toolName)
    }

    @Test
    fun goalEngineDetectsDestructiveArgsForApproval() {
        assertTrue(GoalEngine.needsApproval("reason", "delete all files", false))
        assertTrue(GoalEngine.needsApproval("code_write_file", "{}", false))
        assertFalse(GoalEngine.needsApproval("web_search", "{\"query\":\"weather\"}", false))
    }

    @Test
    fun retiredProvidersMigrateToGemini() {
        assertEquals(listOf(AiProvider.GEMINI), AiProvider.values().toList())
        for (old in listOf("openai","anthropic","openrouter","groq","deepseek","mistral","perplexity","custom"))
            assertEquals(AiProvider.GEMINI, AiProvider.fromId(old))
    }
}
