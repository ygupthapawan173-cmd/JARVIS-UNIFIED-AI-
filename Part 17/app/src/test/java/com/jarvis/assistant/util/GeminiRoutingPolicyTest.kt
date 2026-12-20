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

    @Test fun explicitlySelectedEligibleModelGetsPriorityWithoutDuplicates() {
        assertEquals(listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-2.5-flash-lite"),
            GeminiRest.modelQueue(null, false, false, "gemini-3.1-flash-lite"))
        assertEquals(listOf("gemini-2.5-flash-lite", "gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite"),
            GeminiRest.modelQueue(null, true, false, " models/gemini-2.5-flash-lite "))
        assertEquals(listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite"),
            GeminiRest.modelQueue(listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite"), true, false, "gemini-3.1-flash-lite"))
    }

    @Test fun preferenceCannotBypassDiscoveryGroundingOrExistingAllowlist() {
        val automatic = GeminiRest.modelQueue(null, false, false)
        assertEquals(automatic, GeminiRest.modelQueue(null, false, false, "gemini-flash-latest"))
        assertEquals(automatic, GeminiRest.modelQueue(null, false, false, "gemini-3.1-pro"))
        assertEquals(automatic, GeminiRest.modelQueue(null, false, false, ""))
        assertEquals(listOf("gemini-3.5-flash-lite"), GeminiRest.modelQueue(listOf("gemini-3.5-flash-lite"), false, false, "gemini-3.8-flash"))
        assertEquals(listOf("gemini-2.5-flash-lite"), GeminiRest.modelQueue(null, true, true, "gemini-3.8-flash"))
        assertTrue(GeminiRest.modelQueue(emptyList(), false, false, "gemini-3.8-flash").isEmpty())
    }

    @Test fun switchingBetweenSlotsPreservesCooldownButDoesNotShareIt() {
        val cache = GeminiRest.SlotCache<MutableMap<String, Long>>()
        fun slot(id: String) = cache.get(id) { mutableMapOf() }
        slot("first")["model"] = 75000L
        assertTrue(slot("second").isEmpty())
        assertEquals(75000L, slot("first")["model"])
        slot("third")
        assertEquals(75000L, slot("first")["model"])
        assertTrue(slot("second").isEmpty())
    }

    @Test fun cooldownRespectsRetryHintsAndCapsMalformedOrExcessiveDelays() {
        val body = """{"error":{"details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"83.125s"}]}}"""
        assertEquals(83125L, GeminiRest.retryDelayMs(429, null, body))
        assertEquals(120000L, GeminiRest.retryDelayMs(429, "120", body))
        assertEquals(60000L, GeminiRest.retryDelayMs(429, "-1", "unreadable"))
        assertEquals(86400000L, GeminiRest.retryDelayMs(503, "9999999", ""))
        assertEquals(30000L, GeminiRest.retryDelayMs(502, null, ""))
        assertEquals(30000L, GeminiRest.retryDelayMs(504, null, ""))
        assertEquals(0L, GeminiRest.retryDelayMs(401, "90", body))
    }

    @Test fun cooldownHonorsHttpDateAsWellAsNumericRetryAfter() {
        val now = java.time.Instant.parse("2026-12-20T04:00:00Z").toEpochMilli()
        val future = "Sun, 20 Dec 2026 04:03:00 GMT"
        val past = "Sun, 20 Dec 2026 03:59:00 GMT"
        val excessive = "Tue, 22 Dec 2026 04:00:00 GMT"
        assertEquals(180000L, GeminiRest.retryDelayMs(429, future, "", now))
        assertEquals(180000L, GeminiRest.retryDelayMs(503, future, "", now))
        assertEquals(60000L, GeminiRest.retryDelayMs(429, past, "", now))
        assertEquals(30000L, GeminiRest.retryDelayMs(502, "not a date", "", now))
        assertEquals(86400000L, GeminiRest.retryDelayMs(503, excessive, "", now))
        assertEquals(86400000L, GeminiRest.retryDelayMs(429, "99999999999999999999999999999", "", now))
        assertEquals(0L, GeminiRest.retryDelayMs(401, future, "", now))
        val body = """{"error":{"details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"240s"}]}}"""
        assertEquals(240000L, GeminiRest.retryDelayMs(429, future, body, now))
    }
}
