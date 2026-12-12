package com.jarvis.assistant.ai

import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FallbackRegressionTest {
    @Test fun speakerBargeInRequiresActiveAecAndSustainedNearEndSpeech() {
        val gate = com.jarvis.assistant.audio.SpeakerBargeInGate()
        val pcm = ByteArray(640)
        val voice = com.jarvis.assistant.audio.AudioFrequencyData(0.72f, 210f, 0.5f, 0.3f, 0.1f)
        repeat(12) { assertEquals(null, gate.offer(pcm, voice, 0.03f, 0.5f, false)) }
        repeat(7) { assertEquals(null, gate.offer(pcm, voice, 0.03f, 0.5f, true)) }
        val onset = gate.offer(pcm, voice, 0.03f, 0.5f, true)
        assertEquals(8, onset?.size)
        assertEquals(5120, onset?.sumOf { it.size })
    }
    @Test fun speakerBargeInRejectsEchoNoiseAndIsolatedPeaks() {
        val gate = com.jarvis.assistant.audio.SpeakerBargeInGate()
        val pcm = ByteArray(640)
        val echo = com.jarvis.assistant.audio.AudioFrequencyData(0.35f, 200f, 0.3f, 0.2f, 0.1f)
        val voice = com.jarvis.assistant.audio.AudioFrequencyData(0.7f, 230f, 0.5f, 0.3f, 0.1f)
        val noise = com.jarvis.assistant.audio.AudioFrequencyData(0.8f, 2500f, 0.1f, 0.3f, 0.8f)
        repeat(15) { assertEquals(null, gate.offer(pcm, echo, 0.03f, 0.8f, true)) }
        repeat(15) { assertEquals(null, gate.offer(pcm, noise, 0.03f, 0.8f, true)) }
        repeat(7) { assertEquals(null, gate.offer(pcm, voice, 0.03f, 0.5f, true)) }
        assertEquals(null, gate.offer(pcm, noise, 0.03f, 0.5f, true))
        repeat(7) { assertEquals(null, gate.offer(pcm, voice, 0.03f, 0.5f, true)) }
        assertEquals(8, gate.offer(pcm, voice, 0.03f, 0.5f, true)?.size)
    }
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
    @Test fun parallelReviewProviderPreferencePreservesFallback() {
        assertEquals(listOf("kilo", "nvidia"), CodingEngine.preferredProviderIds(listOf("kilo", "nvidia"), false))
        assertEquals(listOf("nvidia", "kilo"), CodingEngine.preferredProviderIds(listOf("kilo", "nvidia"), true))
        assertEquals(listOf("kilo"), CodingEngine.preferredProviderIds(listOf("kilo"), true))
        assertTrue(CodingEngine.preferredProviderIds(emptyList(), true).isEmpty())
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
