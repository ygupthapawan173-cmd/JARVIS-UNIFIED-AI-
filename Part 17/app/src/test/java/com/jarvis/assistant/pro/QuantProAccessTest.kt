package com.jarvis.assistant.pro

import com.jarvis.assistant.data.model.GeminiConstants
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuantProAccessTest {
    @Test fun quantOnlyInJarvisPro() {
        assertTrue(QuantProAccess.allowsPlugin(GeminiConstants.PERSONALITY_ASSISTANT, QuantProAccess.PLUGIN_ID))
        for (mode in listOf("Girlfriend", "Boyfriend", "Professional", "Focus", "Custom", "")) {
            assertFalse(QuantProAccess.allowsPlugin(mode, QuantProAccess.PLUGIN_ID))
            assertFalse(QuantProAccess.allowsTool(mode, "plugin_qox_crypto_24h"))
            assertFalse(QuantProAccess.allowsTool(mode, "qox_market_clock"))
            assertTrue(QuantProAccess.allowsPlugin(mode, "veela_emotional_core"))
            assertTrue(QuantProAccess.allowsTool(mode, "plugin_weather_city"))
        }
        assertTrue(QuantProAccess.allowsTool(GeminiConstants.PERSONALITY_ASSISTANT, "plugin_qox_crypto_24h"))
    }
}
