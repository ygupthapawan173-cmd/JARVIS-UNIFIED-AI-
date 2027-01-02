package com.jarvis.assistant.automation

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UiAvailabilityTest {
    @Test fun longLockAndSpuriousWakeupsNeverRunEarly() = runBlocking {
        var elapsed = 0L
        assertTrue(UiAvailability.waitForReady({ true }, { elapsed >= 8 * 60 * 60_000L }) {
            elapsed += 15_000L
        })
        assertEquals(8 * 60 * 60_000L, elapsed)
    }

    @Test fun cancelledDuringWaitCannotResumeOnUnlock() = runBlocking {
        var current = true
        var unlocked = false
        assertFalse(UiAvailability.waitForReady({ current }, { unlocked }) {
            current = false
            unlocked = true
        })
    }

    @Test fun immediateUnlockDoesNotWaitAndRechecksAuthorization() = runBlocking {
        assertTrue(UiAvailability.waitForReady({ true }, { true }) { fail("unexpected wait") })
        var checks = 0
        assertFalse(UiAvailability.waitForReady({ ++checks == 1 }, { true }) { fail("unexpected wait") })
    }
}
