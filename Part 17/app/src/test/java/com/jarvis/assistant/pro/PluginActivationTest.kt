package com.jarvis.assistant.pro

import org.junit.Assert.*
import org.junit.Test

class PluginActivationTest {
    private val a = JvaPlugins.Jva("alpha", "Alpha", "tools", "", "First skill", false, false, listOf("weather"))
    private val b = JvaPlugins.Jva("beta", "Beta", "skills", "", "Second skill", false, false, emptyList())
    private val packages = listOf(a, b)

    @Test fun offExcludesInstructionsAndToolsWithoutUninstalling() {
        val enabled = mutableSetOf("beta")
        val prompt = JvaPlugins.promptFor(packages) { it in enabled }
        assertFalse(prompt.contains(a.instructions))
        assertTrue(prompt.contains(b.instructions))
        assertEquals(setOf("weather"), JvaPlugins.disabledTools(packages) { it in enabled })
        assertEquals(2, packages.size)
        enabled.add("alpha")
        assertTrue(JvaPlugins.promptFor(packages) { it in enabled }.contains(a.instructions))
        assertTrue(JvaPlugins.disabledTools(packages) { it in enabled }.isEmpty())
    }

    @Test fun noInstructionsLeakWhenAllAreOff() {
        assertEquals("", JvaPlugins.promptFor(packages) { false })
    }

    @Test fun retiredPackagesAndPersonaRulesStillWin() {
        assertFalse(JvaPlugins.active("veela", true, true))
        assertFalse(JvaPlugins.active(QuantProAccess.PLUGIN_ID, true, false))
        assertFalse(JvaPlugins.active("alpha", false, true))
        assertTrue(JvaPlugins.active("alpha", true, true))
    }
}
