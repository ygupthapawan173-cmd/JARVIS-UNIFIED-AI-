package com.jarvis.assistant.myra.coordination

import org.junit.Assert.*
import org.junit.Test

class MyraHandoffBridgeTest {
    private val proof = ReleaseEvidence(true, true, true, true, true)
    @Test fun wakeRequiresExactFinalConfidentPhrase() {
        val words = listOf(WakeWordSample("hey", .8), WakeWordSample("myra", .9))
        assertTrue(MyraWakeCandidate.matches(words, true))
        assertFalse(MyraWakeCandidate.matches(words, false))
        assertFalse(MyraWakeCandidate.matches(words + WakeWordSample("please", .9), true))
        assertFalse(MyraWakeCandidate.matches(listOf(words[0], WakeWordSample("myra", Double.NaN)), true))
        assertFalse(MyraWakeCandidate.matches(listOf(words[0], WakeWordSample("myra", .5)), true))
    }
    @Test fun noUnverifiedOrDisabledWake() {
        val effects = mutableListOf<ModeEffect>()
        val b = MyraHandoffBridge(AssistantMode.JARVIS, { true }, { effects.add(it) })
        assertEquals(ModeEffect.NoChange, b.wake("hey myra", false, true))
        assertEquals(ModeEffect.NoChange, b.wake("hey myra", true, false))
        assertTrue(effects.isEmpty())
    }
    @Test fun noSecondLeaseBeforeRelease() {
        val effects = mutableListOf<ModeEffect>()
        val b = MyraHandoffBridge(AssistantMode.JARVIS, { true }, { effects.add(it) })
        val stop = b.wake("hey myra", true, true) as ModeEffect.Stop
        assertFalse(b.holdsLease(AssistantMode.MYRA, stop.ticket))
        assertFalse(b.holdsLease(AssistantMode.JARVIS, stop.ticket))
        b.released(AssistantMode.JARVIS, stop.ticket, proof.copy(producersJoined = false))
        assertTrue(b.snapshot().blocked)
        assertEquals(1, effects.size)
        val start = b.released(AssistantMode.JARVIS, stop.ticket, proof) as ModeEffect.Start
        assertEquals(AssistantMode.MYRA, start.mode)
        assertTrue(b.holdsLease(AssistantMode.MYRA, start.ticket))
        assertFalse(b.holdsLease(AssistantMode.JARVIS, start.ticket))
        b.started(AssistantMode.MYRA, start.ticket)
        assertEquals(ModePhase.ACTIVE, b.snapshot().phase)
    }
    @Test fun oldTicketCannotAcknowledgeNewStop() {
        val b = MyraHandoffBridge(AssistantMode.JARVIS, { true }, {})
        val s = b.request(AssistantMode.MYRA) as ModeEffect.Stop
        assertEquals(ModeEffect.Stale, b.released(AssistantMode.JARVIS, s.ticket - 1, proof))
        assertEquals(ModePhase.STOPPING, b.snapshot().phase)
    }
    @Test fun revocationWhileStoppingPreventsMyraStart() {
        val effects = mutableListOf<ModeEffect>()
        var allowed = true
        val b = MyraHandoffBridge(AssistantMode.JARVIS, { allowed }, { effects.add(it) })
        val s = b.request(AssistantMode.MYRA) as ModeEffect.Stop
        allowed = false
        b.released(AssistantMode.JARVIS, s.ticket, proof)
        assertFalse(effects.any { it is ModeEffect.Start })
        assertFalse(b.holdsLease(AssistantMode.MYRA, s.ticket))
        assertEquals(ModePhase.CLEANUP, b.snapshot().phase)
    }
    @Test fun revocationDuringCaptureStopsMyra() {
        var allowed = true
        val b = MyraHandoffBridge(null, { allowed }, {})
        val s = b.request(AssistantMode.MYRA) as ModeEffect.Start
        b.started(s.mode, s.ticket)
        allowed = false
        assertFalse(b.holdsLease(s.mode, s.ticket))
        assertTrue(b.recheck() is ModeEffect.Stop)
        assertEquals(ModePhase.STOPPING, b.snapshot().phase)
    }
    @Test fun verifiedReturnToJarvisRequiresFullRelease() {
        val b = MyraHandoffBridge(AssistantMode.MYRA, { true }, {})
        val s = b.wake("hey jarvis", true, true) as ModeEffect.Stop
        assertEquals(ModeEffect.NoChange, b.released(s.mode, s.ticket, proof.copy(transportTerminated = false)))
        val next = b.released(s.mode, s.ticket, proof) as ModeEffect.Start
        assertEquals(AssistantMode.JARVIS, next.mode)
    }
    @Test fun dispatchFailureCannotGrantOtherLease() {
        val b = MyraHandoffBridge(AssistantMode.JARVIS, { true }, { error("host unavailable") })
        b.request(AssistantMode.MYRA)
        assertTrue(b.snapshot().blocked)
        assertFalse(b.holdsLease(AssistantMode.MYRA, b.snapshot().ticket))
    }
}
