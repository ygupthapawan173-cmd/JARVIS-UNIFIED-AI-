package com.jarvis.assistant.background

import org.junit.Assert.*
import org.junit.Test

class ForegroundStartTest {
    @Test fun deniedMicrophoneDoesNotStartSession() {
        var attempts = 0
        val denied: () -> Unit = { attempts++; throw SecurityException() }
        assertFalse(ForegroundStart.promote(true, denied, denied, denied))
        assertEquals(3, attempts)
    }

    @Test fun acceptedTypeStopsFurtherAttempts() {
        val unexpected: () -> Unit = { fail("unexpected fallback") }
        assertTrue(ForegroundStart.promote(true, {}, unexpected, unexpected))
        assertTrue(ForegroundStart.promote(true, { throw IllegalStateException() }, {}, unexpected))
        assertTrue(ForegroundStart.promote(true, { throw SecurityException() }, { throw SecurityException() }, {}))
    }

    @Test fun legacyStartCanAlsoBeDenied() {
        val unexpected: () -> Unit = { fail("unexpected typed foreground call") }
        assertFalse(ForegroundStart.promote(false, unexpected, unexpected) { throw SecurityException() })
        assertTrue(ForegroundStart.promote(false, unexpected, unexpected) {})
    }
}
