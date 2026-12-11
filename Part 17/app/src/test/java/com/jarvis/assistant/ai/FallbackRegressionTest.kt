package com.jarvis.assistant.ai

import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FallbackRegressionTest {
    @Test fun skipsFailedCodingProviderAndStopsOnSuccess() {
        val calls = mutableListOf<String>()
        val result = CodingEngine.firstSuccess(listOf("kilo", "nvidia", "unused")) {
            calls.add(it)
            if (it == "kilo") AiResult(null, "HTTP 410") else AiResult("ready", null)
        }
        assertEquals(listOf("kilo", "nvidia"), calls)
        assertEquals("ready", result.text)
    }
    @Test fun emptyCodingResponseDoesNotStopFallback() {
        val calls = mutableListOf<String>()
        val result = CodingEngine.firstSuccess(listOf("empty", "ready")) {
            calls.add(it)
            if (it == "empty") AiResult("   ", null) else AiResult("ready", null)
        }
        assertEquals(listOf("empty", "ready"), calls)
        assertEquals("ready", result.text)
    }
    @Test fun allCodingCandidatesFailedReturnsUsefulError() {
        val result = CodingEngine.firstSuccess(listOf("kilo", "nvidia")) {
            AiResult(null, "$it HTTP 410")
        }
        assertTrue(!result.ok)
        assertTrue(result.error.orEmpty().contains("HTTP 410"))
    }
    @Test fun unavailableCatalogModelNotSelected() {
        assertTrue(CodingEngine.eligibleNvidia(listOf("retired-model")).isEmpty())
        assertEquals(listOf("openai/gpt-oss-120b"), CodingEngine.eligibleNvidia(listOf("openai/gpt-oss-120b")))
    }
    @Test fun explicitTeluguAndEnglishOpenApp() {
        for (phrase in listOf("వాట్సాప్ ఓపెన్ చేయి", "వాట్సాప్ ఓపెన్ చెయ్", "open WhatsApp", "WhatsApp open chey")) {
            assertEquals(JarvisCommand.OpenApp("whatsapp"), CommandParser.parse(phrase).command)
        }
        assertEquals(JarvisCommand.OpenApp("youtube"), CommandParser.parse("యూట్యూబ్ ఓపెన్ చేయి").command)
    }
}
