package com.jarvis.assistant.pro

import org.junit.Assert.*
import org.junit.Test

class VeelaSessionStateTest {
    @Test fun explicitModeAndToneOnly() {
        val s = VeelaSessionState()
        assertNull(s.observeUser("spicy mode"))
        s.activate(true)
        assertEquals(VeelaSessionState.Mode.ROMANTIC, s.observeUser("రొమాంటిక్ మోడ్ ఆన్ చేయి")?.mode)
        assertEquals(VeelaSessionState.Mode.ROMANTIC, s.observeUser("What is spicy mode?")?.mode)
        assertEquals(VeelaSessionState.Tone.CALM, s.observeUser("నెమ్మదిగా మాట్లాడు")?.tone)
        assertEquals(VeelaSessionState.Mode.NORMAL, s.observeUser("exit veela")?.mode)
        assertEquals(VeelaSessionState.Tone.NATURAL, s.snapshot()?.tone)
    }

    @Test fun separateSessionsAndResetRejectStaleReplies() {
        val a = VeelaSessionState()
        val b = VeelaSessionState()
        a.activate(true)
        b.activate(true)
        val old = a.observeUser("spicy mode")!!
        assertEquals(VeelaSessionState.Mode.NORMAL, b.snapshot()?.mode)
        assertFalse(a.remember(old.epoch, "How was your day?"))
        assertTrue(a.remember(old.epoch, "రోజు ఎలా గడిచింది?"))
        assertTrue(a.snapshot()!!.promptHint().contains("near-duplicate"))
        a.reset()
        a.activate(true)
        assertFalse(a.remember(old.epoch, "A late response"))
        assertTrue(a.snapshot()!!.replies.isEmpty())
        assertEquals(VeelaSessionState.Mode.NORMAL, a.snapshot()?.mode)
    }

    @Test fun boundedMemoryAndConceptMatching() {
        val s = VeelaSessionState()
        s.activate(true)
        val epoch = s.snapshot()!!.epoch
        repeat(8) { s.remember(epoch, "Sample response number " + it) }
        assertEquals(6, s.snapshot()!!.replies.size)
        assertFalse(s.snapshot()!!.replies.any { it.endsWith(" 0") })
        assertTrue(VeelaSessionState.isDuplicate("Have you eaten lunch?", listOf("భోజనం చేశావా?")))
        assertFalse(VeelaSessionState.isDuplicate("Today I read a book", listOf("భోజనం చేశావా?")))
    }

    @Test fun intentionalRepeatsAndCommandsAreExempt() {
        assertFalse(VeelaSessionState.eligibleForRewrite("repeat that again"))
        assertFalse(VeelaSessionState.eligibleForRewrite("మళ్ళీ చెప్పు"))
        assertFalse(VeelaSessionState.eligibleForRewrite("open WhatsApp"))
        assertFalse(VeelaSessionState.eligibleForRewrite("adult mode"))
        assertTrue(VeelaSessionState.eligibleForRewrite("Tell me something fun"))
    }
}
