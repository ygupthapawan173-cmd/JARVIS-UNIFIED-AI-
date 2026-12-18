package com.jarvis.assistant.pro

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PluginReleasePolicyTest {
    private val local = """{"jva":1,"id":"sample","tools":[{"name":"first"},{"name":"second","description":"local"}]}"""

    @Test fun compareNumericStoreVersionsWithoutDowngrading() {
        assertTrue(PluginReleasePolicy.newer("1.10", "1.9"))
        assertTrue(PluginReleasePolicy.newer("2.1", ""))
        assertTrue(PluginReleasePolicy.newer("2.0", "2.0-rc1"))
        assertFalse(PluginReleasePolicy.newer("1.9", "1.10"))
        assertFalse(PluginReleasePolicy.newer("v2.1", "2.1.0"))
        assertFalse(PluginReleasePolicy.newer("1", "1.0"))
        assertFalse(PluginReleasePolicy.newer("2.0-beta", "2"))
        assertFalse(PluginReleasePolicy.newer("latest", "2.0"))
        assertFalse(PluginReleasePolicy.newer("2", "local-edit"))
        assertFalse(PluginReleasePolicy.newer("9".repeat(200), "1"))
    }

    @Test fun repairKeepsRegisteredToolsAndUsesInstalledDefinition() {
        val result = PluginReleasePolicy.missingDefinitions("sample", local, setOf("first"), emptySet())
        assertEquals(setOf("second"), result.keys)
        assertEquals("local", JSONObject(result.getValue("second")).getString("description"))
        assertTrue(PluginReleasePolicy.missingDefinitions("sample", local, setOf("first", "second"), emptySet()).isEmpty())
    }

    @Test fun rejectMismatchedOwnerAndDuplicateNamesBeforeWriting() {
        fun rejected(text: String, others: Set<String> = emptySet()) =
            runCatching { PluginReleasePolicy.missingDefinitions("sample", text, emptySet(), others) }.isFailure
        assertTrue(rejected(local.replace("sample", "different")))
        assertTrue(rejected(local.replace("second", "first")))
        assertTrue(rejected(local, setOf("second")))
    }
}
