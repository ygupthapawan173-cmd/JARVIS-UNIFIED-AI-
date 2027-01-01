package com.jarvis.assistant.ultron

import com.jarvis.assistant.ai.HybridBrainRouter
import org.junit.Assert.*
import org.junit.Test

class AutomationReleaseTest {
    @Test fun labelsAreExactAfterNormalization() {
        assertTrue(UltronPolicy.sameLabel("  NEXT   page", "Next page"))
        assertTrue(UltronPolicy.sameLabel("తెలుగు పాటలు", "తెలుగు  పాటలు"))
        assertFalse(UltronPolicy.sameLabel("Next", "Next page"))
        assertFalse(UltronPolicy.sameLabel("", " "))
    }
    @Test fun preserveCompletedSteps() {
        val prior = listOf("first","second","last")
        assertEquals(listOf("first","alternate","finish"),UltronPolicy.replan(prior,1,"alternate\nfinish"))
        assertNull(UltronPolicy.replan(prior,1,"SECOND"))
        assertNull(UltronPolicy.replan(prior,3,"new"))
        assertNull(UltronPolicy.replan(prior,1,"task\n".repeat(8)))
    }
    @Test fun neverRepeatWrites() {
        assertTrue(UltronPolicy.canRetry("GET",503,1))
        assertFalse(UltronPolicy.canRetry("GET",503,2))
        assertFalse(UltronPolicy.canRetry("POST",503,1))
        assertFalse(UltronPolicy.canRetry("GET",429,1))
    }
    @Test fun geminiKeepsFastAndMediaModesSeparate() {
        assertFalse(HybridBrainRouter.plan("Hi", false, false, true, true).strongModel)
        assertTrue(HybridBrainRouter.plan("Hi", true, false, false, true).strongModel)
        assertTrue(HybridBrainRouter.plan("Hi", false, true, false, true).strongModel)
    }
    @Test fun latencyUsesNearestRank() {
        assertNull(UltronPolicy.percentile(emptyList(),95))
        assertEquals(3L,UltronPolicy.percentile(listOf(9L,1L,3L),50)!!)
        assertEquals(9L,UltronPolicy.percentile(listOf(9L,1L,3L),95)!!)
    }
}
