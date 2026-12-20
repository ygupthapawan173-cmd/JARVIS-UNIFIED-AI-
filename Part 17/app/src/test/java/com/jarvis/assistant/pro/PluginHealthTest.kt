package com.jarvis.assistant.pro

import org.junit.Assert.*
import org.junit.Test

class PluginHealthTest {
    @Test fun countsDistinctRegistrationsWithoutConfusingActivationWithAvailability() {
        val partial = PluginHealth.inspect(listOf("alpha", "alpha", "beta"), setOf("alpha"), true, true)
        assertTrue(partial.enabled)
        assertEquals(2, partial.toolCount)
        assertEquals(1, partial.registeredCount)
        assertEquals(1, partial.missingCount)
        val disabled = PluginHealth.inspect(listOf("alpha"), setOf("alpha"), false, true)
        assertFalse(disabled.enabled)
        assertEquals(0, disabled.missingCount)
        val restricted = PluginHealth.inspect(listOf("alpha"), setOf("alpha"), true, false)
        assertFalse(restricted.enabled)
        assertFalse(restricted.allowed)
        assertEquals(0, restricted.missingCount)
    }

    @Test fun activationLabelShowsMissingRegistrationsAndRestrictions() {
        assertEquals("Enabled · registration incomplete", PluginHealth.inspect(listOf("a", "b"), setOf("a"), true, true).activationLabel)
        assertEquals("Enabled", PluginHealth.inspect(listOf("a"), setOf("a"), true, true).activationLabel)
        assertEquals("Disabled", PluginHealth.inspect(listOf("a"), emptySet(), false, true).activationLabel)
        assertEquals("Unavailable", PluginHealth.inspect(listOf("a"), setOf("a"), true, false).activationLabel)
    }

    @Test fun importReadsCompleteUtf8WithinByteLimit() {
        val data = "తెలుగు".toByteArray(Charsets.UTF_8)
        assertEquals("తెలుగు", PluginImportLimits.readUtf8(data.inputStream(), data.size))
        assertEquals("", PluginImportLimits.readUtf8(byteArrayOf().inputStream(), 10))
    }

    @Test fun oversizedImportIsRejectedAfterOnlyOneExtraByte() {
        val data = ByteArray(100)
        val stream = java.io.ByteArrayInputStream(data)
        val error = runCatching { PluginImportLimits.readUtf8(stream, 10) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertEquals(89, stream.available())
    }

    @Test fun malformedUtf8IsRejectedInsteadOfSilentlyChangingPluginText() {
        val valid = "తెలుగు 😀 \uFFFD"
        assertEquals(valid, PluginImportLimits.readUtf8(valid.toByteArray(Charsets.UTF_8).inputStream()))
        for (bytes in listOf(
            byteArrayOf(0xC3.toByte()),
            byteArrayOf(0x80.toByte()),
            byteArrayOf(0xC0.toByte(), 0xAF.toByte()),
            byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()),
            byteArrayOf(0xF0.toByte(), 0x9F.toByte(), 0x98.toByte())
        )) {
            val error = runCatching { PluginImportLimits.readUtf8(bytes.inputStream()) }.exceptionOrNull()
            assertTrue(error is IllegalArgumentException)
            assertEquals("Plugin file is not valid UTF-8.", error?.message)
        }
    }
}
