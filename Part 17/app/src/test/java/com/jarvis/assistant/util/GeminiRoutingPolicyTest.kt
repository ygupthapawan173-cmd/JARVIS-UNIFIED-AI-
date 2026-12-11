package com.jarvis.assistant.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiRoutingPolicyTest {
    @Test fun routesFastAndStrongRequestsDifferently() {
        assertEquals("gemini-3.5-flash-lite", GeminiRest.modelQueue(null, false, false).first())
        assertEquals("gemini-3.8-flash", GeminiRest.modelQueue(null, true, false).first())
    }

    @Test fun filtersUndiscoveredAndPaidOnlyModels() {
        assertEquals(listOf("gemini-3.1-flash-lite"), GeminiRest.modelQueue(listOf("gemini-3.1-flash-lite", "gemini-3.1-pro"), true, false))
        assertTrue(GeminiRest.modelQueue(emptyList(), false, false).isEmpty())
    }

    @Test fun separatesFreeGroundingFromTextRouting() {
        assertEquals(listOf("gemini-2.5-flash-lite"), GeminiRest.modelQueue(null, true, true))
        assertTrue(GeminiRest.modelQueue(listOf("gemini-3.8-flash"), true, true).isEmpty())
    }

    @Test fun keepsDeterministicFallbackOrder() {
        assertEquals(listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-2.5-flash-lite"),
            GeminiRest.modelQueue(listOf("gemini-2.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.5-flash-lite"), false, false))
    }
}
