package com.jarvis.assistant.pro

import org.junit.Assert.*
import org.junit.Test

class VeelaConversationPolicyTest {
    @Test fun activationIsScopedAndRequiresInstalledSkill() {
        assertTrue(VeelaConversationPolicy.enabled(true, listOf("veela_unbound_x")))
        assertTrue(VeelaConversationPolicy.enabled(true, listOf("veela_passion_x")))
        assertFalse(VeelaConversationPolicy.enabled(false, VeelaConversationPolicy.skillIds))
        assertFalse(VeelaConversationPolicy.enabled(true, listOf("study_buddy")))
    }

    @Test fun normalizedTeluguDuplicatesAndDistinctReplies() {
        assertEquals(1.0, VeelaConversationPolicy.similarity("బావా, ఈ రోజు ఎలా గడిచింది?", "బావా ఈ రోజు ఎలా గడిచింది"), 0.0001)
        assertTrue(VeelaConversationPolicy.similarity("బావా ఈ రోజు ఎలా గడిచింది", "పుస్తకం చదవడం నాకు సరదా") < 0.78)
        assertEquals(0.0, VeelaConversationPolicy.similarity("సరే", "సరే"), 0.0001)
    }

    @Test fun repeatedOpeningsNicknamesAndQuestionsProduceHints() {
        val hint = VeelaConversationPolicy.recentPatternHint(listOf(
            "బావా ఈ రోజు ఎలా గడిచింది?", "బావా ఈ రోజు ఎలా గడిచింది?"
        ))
        assertTrue(hint.contains("near-duplicate"))
        assertTrue(hint.contains("Vary the opening"))
        assertTrue(hint.contains("pet names"))
        assertTrue(hint.contains("question ending"))
        assertEquals("", VeelaConversationPolicy.recentPatternHint(emptyList()))
    }

    @Test fun oldRepliesOutsideWindowAreIgnored() {
        val repeated = "This is a long repeated opening."
        val recent = listOf(repeated, "A first different reply", "B second different reply",
            "C third different reply", "D fourth different reply", "E fifth different reply", repeated)
        assertFalse(VeelaConversationPolicy.recentPatternHint(recent).contains("near-duplicate"))
    }
}
