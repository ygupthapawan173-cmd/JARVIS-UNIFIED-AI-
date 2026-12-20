package com.jarvis.assistant.ui.part12

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreSearchTest {
    @Test fun blankQueryIncludesAll() {
        assertTrue(StoreSearch.matches("  ", "Daily Planner"))
    }

    @Test fun matchesWordsAcrossMetadata() {
        assertTrue(StoreSearch.matches(" TOOLS  planner ", "Daily Planner", "tools"))
        assertFalse(StoreSearch.matches("tools missing", "Daily Planner", "tools"))
    }

    @Test fun supportsTeluguAndLiteralInput() {
        assertTrue(StoreSearch.matches("వాతావరణం", "రోజువారీ వాతావరణం"))
        assertFalse(StoreSearch.matches(".*", "anything"))
    }
}
