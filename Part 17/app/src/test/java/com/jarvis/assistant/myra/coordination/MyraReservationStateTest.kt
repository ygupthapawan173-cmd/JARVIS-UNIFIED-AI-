package com.jarvis.assistant.myra.coordination

import org.junit.Assert.*
import org.junit.Test

class MyraReservationStateTest {
    @Test fun exclusiveReservation() {
        val state = MyraReservationState()
        val ticket = requireNotNull(state.acquire())
        assertTrue(state.held(ticket))
        assertTrue(state.busy())
        assertNull(state.acquire())
        assertFalse(state.markLegacyUse())
    }
    @Test fun staleTicketCannotUnlock() {
        val state = MyraReservationState()
        val first = requireNotNull(state.acquire())
        assertTrue(state.release(first))
        val second = requireNotNull(state.acquire())
        assertFalse(state.release(first))
        assertTrue(state.held(second))
    }
    @Test fun legacyUseBlocksExperimentalVoiceButNotJarvis() {
        val state = MyraReservationState()
        assertTrue(state.markLegacyUse())
        assertFalse(state.eligible())
        assertNull(state.acquire())
        assertTrue(state.markLegacyUse())
        assertFalse(state.busy())
    }
    @Test fun successfulReleaseAllowsLegacyButNoFurtherMyra() {
        val state = MyraReservationState()
        val ticket = requireNotNull(state.acquire())
        assertTrue(state.release(ticket))
        assertTrue(state.markLegacyUse())
        assertNull(state.acquire())
    }
}
