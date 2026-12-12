package com.jarvis.assistant.pro

import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import com.jarvis.assistant.ui.part12.PluginStoreActivity

class LocalRevisionTest {
    @Test fun validOfflineSkill() {
        assertNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"my_skill","name":"Skill","category":"skills","instructions":"Summarize text"}"""))
    }

    @Test fun validOfflineApp() {
        assertNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"my_app","name":"App","category":"apps","html":"<html><body>Hello</body></html>"}"""))
    }

    @Test fun rejectsPathTraversalAndEmptyApps() {
        assertNotNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"../other","name":"App","category":"apps","html":"Hello"}"""))
        assertNotNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"my_app","name":"App","category":"apps","instructions":"Nothing"}"""))
    }

    @Test fun rejectsToolsAndPcScripts() {
        assertNotNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"my_skill","name":"Skill","category":"skills","instructions":"Test","tools":[]}"""))
        assertNotNull(JvaPlugins.validateLocalRevision("""{"jva":1,"id":"my_skill","name":"Skill","category":"skills","instructions":"Test","python":"print(1)"}"""))
    }
    @Test fun officialRawCatalogProducesSafePluginUrls() {
        val source = PluginStoreActivity.DEFAULT_SOURCE
        val listing = PluginStoreActivity.rawIndexListing(source,
            """{"schemaVersion":1,"files":["veela_emotional_core.jva","universal_tool_studio_rw.jva"]}""")
        assertEquals(2, listing.length())
        assertEquals("file", listing.getJSONObject(0).getString("type"))
        assertEquals("https://raw.githubusercontent.com/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/main/plugin-store/veela_emotional_core.jva",
            listing.getJSONObject(0).getString("download_url"))
        assertTrue(PluginStoreActivity.rawIndexUrl(source)!!.endsWith("/index.json"))
        assertNull(PluginStoreActivity.rawIndexUrl("other/repo/plugins"))
    }

    @Test fun rawCatalogRejectsUnsafeOrDuplicateEntries() {
        val source = PluginStoreActivity.DEFAULT_SOURCE
        for (entry in listOf(
            """{"schemaVersion":1,"files":["../evil.jva"]}""",
            """{"schemaVersion":1,"files":["https://other.example/x.jva"]}""",
            """{"schemaVersion":1,"files":["a.jva","a.jva"]}""",
            """{"schemaVersion":2,"files":["a.jva"]}""",
            """{"schemaVersion":1,"files":[]}"""
        )) {
            assertThrows(IllegalArgumentException::class.java) { PluginStoreActivity.rawIndexListing(source, entry) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            PluginStoreActivity.rawIndexListing("other/repo/plugins", """{"schemaVersion":1,"files":["a.jva"]}""")
        }
    }
}
