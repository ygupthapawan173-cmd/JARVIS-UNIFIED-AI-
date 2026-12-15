package com.jarvis.assistant.pro
import org.junit.Assert.*
import org.junit.Test
class QuantLevelStateTest {
    @Test fun snapshotNotExecution() {
        assertTrue(QuantLevelState.valid("LONG",100.0,120.0,90.0))
        assertTrue(QuantLevelState.valid("SHORT",100.0,90.0,110.0))
        assertFalse(QuantLevelState.valid("LONG",100.0,90.0,120.0))
        assertEquals("AT OR ABOVE TARGET LEVEL", QuantLevelState.status("LONG",100.0,120.0,90.0,121.0,999L,1000L))
        assertEquals("UNVERIFIED / STALE", QuantLevelState.status("LONG",100.0,120.0,90.0,121.0,1L,130000L))
        assertEquals("UNVERIFIED / STALE", QuantLevelState.status("SHORT",100.0,90.0,110.0,Double.NaN,1L,2L))
    }
}
