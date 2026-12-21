package com.jarvis.assistant.network

import org.junit.Assert.*
import org.junit.Test

class LiveRecoveryTest {
    @Test fun boundedBackoffAndLiveReset() {
        val r=LiveRecovery()
        for(ms in listOf(1000L,2000L,4000L,8000L,16000L,30000L,30000L)){
            val (delay,signal)=r.arm()
            assertEquals(ms,delay)
            assertTrue(r.claim(signal))
        }
        r.reset()
        assertEquals(1000L,r.arm().first)
    }

    @Test fun manualAndNetworkRecoveryWakeOneRetry(){
        val r=LiveRecovery()
        assertFalse(r.expedite())
        val signal=r.arm().second
        assertTrue(r.expedite())
        assertTrue(signal.isCompleted)
        assertFalse(r.expedite())
        assertTrue(r.claim(signal))
        assertFalse(r.claim(signal))
        assertFalse(r.expedite())
    }

    @Test fun replacedAndStoppedWaitersCannotResume(){
        val r=LiveRecovery()
        val first=r.arm().second
        val second=r.arm().second
        assertFalse(r.claim(first))
        r.reset()
        assertFalse(r.claim(second))
        assertFalse(r.expedite())
    }
}