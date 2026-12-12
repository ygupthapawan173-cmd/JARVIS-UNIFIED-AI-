package com.jarvis.assistant.pro

import com.jarvis.assistant.data.model.GeminiConstants
import org.junit.Assert.*
import org.junit.Test

class TeluguRegionalProfileTest {
    @Test fun defaultPersonaOnlyAndLanguageScoped() {
        val jarvis = GeminiConstants.PERSONALITY_ASSISTANT
        assertTrue(TeluguRegionalProfile.applies(jarvis, "Telugu"))
        assertTrue(TeluguRegionalProfile.applies(jarvis, "Auto"))
        assertFalse(TeluguRegionalProfile.applies(jarvis, "English"))
        assertFalse(TeluguRegionalProfile.applies(null, "Telugu"))
        assertFalse(TeluguRegionalProfile.applies(jarvis, null))
        for (persona in listOf(GeminiConstants.PERSONALITY_GIRLFRIEND,
            GeminiConstants.PERSONALITY_BOYFRIEND, GeminiConstants.PERSONALITY_PROFESSIONAL,
            GeminiConstants.PERSONALITY_COMPANION, "custom:123")) {
            assertEquals("", TeluguRegionalProfile.prompt(persona, "Telugu"))
        }
    }

    @Test fun allRegionsAndDeliveryInstructionsPresent() {
        val prompt = TeluguRegionalProfile.prompt(GeminiConstants.PERSONALITY_ASSISTANT, "Auto")
        for (phrase in listOf("ఏంటండోయ్", "ఏంటండీ బాబూ", "ఇట్టా చేద్దాం", "గిట్ల చేద్దాం",
            "ఏందబ్బా", "ఏందన్నా", "no profanity", "existing selected voice", "verified success")) {
            assertTrue(phrase, prompt.contains(phrase))
        }
    }
}
