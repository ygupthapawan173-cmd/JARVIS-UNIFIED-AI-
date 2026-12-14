package com.jarvis.assistant.myra.voice

import org.junit.Assert.*
import org.junit.Test

class MyraRuntimeDriverTest {
    private class Port : MyraRuntimePort {
        var isReady = false
        var isTerminal = false
        var release = true
        var opens = 0
        var pumps = 0
        var connects = 0
        var stops = 0
        override fun connect(): Long { connects++; return 1 }
        override fun ready(token: Long) = isReady
        override fun openAudio(): Boolean { opens++; return true }
        override fun pump(token: Long): Boolean { pumps++; return true }
        override fun closeAudio() = release
        override fun disconnect(token: Long) { stops++ }
        override fun terminal(token: Long) = isTerminal
    }
    @Test fun noConsentNoConnection() {
        val p = Port()
        val d = MyraRuntimeDriver(p, { false }, { 0L })
        assertFalse(d.start()); assertEquals(0, p.connects)
    }
    @Test fun noCaptureUntilReady() {
        val p = Port()
        val d = MyraRuntimeDriver(p, { true }, { 0L })
        assertTrue(d.start()); d.tick(); assertEquals(0, p.opens)
        p.isReady = true; d.tick(); assertEquals(1, p.opens)
        assertEquals(MyraRuntimePhase.ACTIVE, d.phase)
    }
    @Test fun revokedLeaseStopsBeforePump() {
        val p = Port(); var allowed = true
        val d = MyraRuntimeDriver(p, { allowed }, { 0L })
        d.start(); p.isReady = true; d.tick()
        val count = p.pumps; allowed = false; d.tick()
        assertEquals(count, p.pumps); assertEquals(1, p.stops)
        assertEquals(MyraRuntimePhase.STOPPING, d.phase)
    }
    @Test fun releaseNeedsTerminalCallback() {
        val p = Port()
        val d = MyraRuntimeDriver(p, { true }, { 0L })
        d.start(); d.stop(); d.tick()
        assertEquals(MyraRuntimePhase.STOPPING, d.phase)
        p.isTerminal = true; d.tick()
        assertEquals(MyraRuntimePhase.RELEASED, d.phase)
    }
    @Test fun timeoutBlocksAndLateTerminalCanRelease() {
        val p = Port(); var now = 0L
        val d = MyraRuntimeDriver(p, { true }, { now })
        d.start(); d.stop(); now = 5000L; d.tick()
        assertEquals(MyraRuntimePhase.BLOCKED, d.phase)
        p.isTerminal = true; d.tick()
        assertEquals(MyraRuntimePhase.RELEASED, d.phase)
    }
    @Test fun terminalCannotOverrideFailedAudioRelease() {
        val p = Port(); p.release = false
        var now = 0L
        val d = MyraRuntimeDriver(p, { true }, { now })
        d.start(); d.stop(); p.isTerminal = true; now = 5000L; d.tick()
        assertEquals(MyraRuntimePhase.BLOCKED, d.phase)
        assertFalse(d.start())
    }
}
