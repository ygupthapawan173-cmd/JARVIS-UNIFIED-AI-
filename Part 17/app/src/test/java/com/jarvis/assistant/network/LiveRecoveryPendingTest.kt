package com.jarvis.assistant.network

import org.junit.Assert.*
import org.junit.Test

class LiveRecoveryPendingTest {
    @Test fun replacingTransientWaitLeavesNoExpeditableTicket() {
        val recovery = LiveRecovery()
        val first = recovery.arm()
        recovery.clearPending()
        assertFalse(recovery.expedite())
        assertFalse(recovery.claim(first.second))

        val second = recovery.arm()
        assertEquals(2_000L, second.first)
        assertFalse(recovery.claim(first.second))
        assertTrue(recovery.expedite())
        assertTrue(recovery.claim(second.second))
        assertFalse(recovery.expedite())
        recovery.reset()
        assertEquals(1_000L, recovery.arm().first)
    }
}
