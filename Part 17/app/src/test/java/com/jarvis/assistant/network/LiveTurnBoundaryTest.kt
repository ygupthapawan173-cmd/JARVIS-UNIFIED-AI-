package com.jarvis.assistant.network
import org.junit.Assert.*
import org.junit.Test
class LiveTurnBoundaryTest {
    @Test fun generationIsNotFinalAndDuplicateFinalIsIgnored() {
        val gate=LiveTurnBoundary()
        gate.observeContent()
        assertFalse(gate.finish(false,false))
        assertTrue(gate.finish(true,false))
        assertFalse(gate.finish(true,false))
        assertFalse(gate.finish(false,true))
    }
    @Test fun newTurnAndNewConnectionCanComplete() {
        val gate=LiveTurnBoundary()
        assertTrue(gate.finish(true,false))
        gate.observeContent()
        assertTrue(gate.finish(false,true))
        gate.reset()
        assertTrue(gate.finish(true,false))
    }
}
