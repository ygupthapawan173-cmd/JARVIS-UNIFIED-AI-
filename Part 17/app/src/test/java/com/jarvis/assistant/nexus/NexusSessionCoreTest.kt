package com.jarvis.assistant.nexus

import org.junit.Assert.*
import org.junit.Test

class NexusSessionCoreTest {
    private var time = 100L
    private val core = NexusSessionCore({ time })

    @Test fun idleByDefault() {
        assertEquals(NexusSessionCore.State.IDLE, core.snapshot(true).state)
        assertEquals(0L, core.snapshot(true).remainingMs)
    }

    @Test fun rejectsNonUserStart() {
        assertFalse(core.startPreview(false, true))
    }

    @Test fun rejectsLockedStart() {
        assertFalse(core.startPreview(true, false))
    }

    @Test fun startsOnExplicitUnlockedRequest() {
        assertTrue(core.startPreview(true, true))
        assertEquals(60_000L, core.snapshot(true).remainingMs)
    }

    @Test fun duplicateStartDoesNotExtendSession() {
        assertTrue(core.startPreview(true, true))
        time += 1000L
        assertFalse(core.startPreview(true, true))
        assertEquals(59_000L, core.snapshot(true).remainingMs)
    }

    @Test fun expiresAtDeadline() {
        core.startPreview(true, true)
        time += 60_000L
        assertEquals(NexusSessionCore.State.EXPIRED, core.snapshot(true).state)
        assertEquals(0L, core.snapshot(true).remainingMs)
    }

    @Test fun explicitStopIsPersistent() {
        core.startPreview(true, true)
        core.stop()
        assertEquals(NexusSessionCore.State.STOPPED, core.snapshot(true).state)
        assertEquals(0L, core.snapshot(true).remainingMs)
    }

    @Test fun lockStopsPreview() {
        core.startPreview(true, true)
        assertEquals(NexusSessionCore.State.STOPPED, core.snapshot(false).state)
        assertEquals(NexusSessionCore.State.STOPPED, core.snapshot(true).state)
    }

    @Test fun backwardClockExpiresSession() {
        core.startPreview(true, true)
        time--
        assertEquals(NexusSessionCore.State.EXPIRED, core.snapshot(true).state)
    }

    @Test fun restartRequiresNewExplicitRequest() {
        core.startPreview(true, true)
        core.stop()
        assertFalse(core.startPreview(false, true))
        assertTrue(core.startPreview(true, true))
    }
}
