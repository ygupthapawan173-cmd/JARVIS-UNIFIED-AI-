package com.jarvis.assistant.audio;

import java.util.concurrent.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class VoiceTurnGateTest {
    @Test public void leaseOnlyStartsFromAMatchAndDoesNotSlide() {
        VoiceTurnGate gate = new VoiceTurnGate();
        long first = gate.begin(false, true, 100);
        assertFalse(gate.authorized(first, true));
        assertTrue(gate.authorized(first, false));
        assertTrue(gate.confirm(first, 100));
        long second = gate.begin(false, true, 119_999);
        assertTrue(gate.authorized(second, true));
        assertTrue(gate.inheritLease(second, 120_099));
        long third = gate.begin(false, true, 120_100);
        assertFalse(gate.authorized(third, true));
        assertFalse(gate.leaseActive(120_100));
        long text = gate.begin(true, false, 120_200);
        assertTrue(gate.authorized(text, true));
        assertFalse(gate.leaseActive(120_200));
        gate.recordWakeMatch(130_000);
        long wake = gate.begin(false, true, 130_001);
        assertTrue(gate.authorized(wake, true));
        gate.clearLease();
        assertFalse(gate.authorized(gate.begin(false, true, 130_002), true));
    }

    @Test public void completedOrDeniedTurnsCannotBeReverified() {
        VoiceTurnGate gate = new VoiceTurnGate();
        long first = gate.begin(false, false, 0);
        assertTrue(gate.deny(first));
        assertFalse(gate.confirm(first, 10));
        assertFalse(gate.authorized(first, true));
        long next = gate.begin(false, false, 10);
        assertTrue(gate.seal(next));
        assertFalse(gate.confirm(next, 20));
        assertTrue(gate.requestFinalization(next));
        assertTrue(gate.claimFinalization());
        assertFalse(gate.claimFinalization());
        assertFalse(gate.requestFinalization(next));

        long other = gate.begin(false, false, 20);
        assertTrue(gate.requestFinalization(other));
        long replacement = gate.begin(false, false, 21);
        assertFalse(gate.claimFinalization());
        assertFalse(gate.requestFinalization(other));
        assertTrue(gate.requestFinalization(replacement));
        assertTrue(gate.claimFinalization());
    }

    @Test public void concurrentOldMatchesAndCompletionsNeverAuthorizeNewTurn() throws Exception {
        VoiceTurnGate gate = new VoiceTurnGate();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            for (int round = 0; round < 100; round++) {
                gate.clearLease();
                long old = gate.begin(false, true, round);
                long next = gate.begin(false, true, round);
                Future<?>[] jobs = new Future<?>[4];
                for (int w = 0; w < jobs.length; w++) {
                    jobs[w] = pool.submit(() -> {
                        for (int j = 0; j < 16; j++) {
                            assertFalse(gate.confirm(old, 1000));
                            assertFalse(gate.deny(old));
                            assertFalse(gate.requestFinalization(old));
                            assertFalse(gate.authorized(old, false));
                        }
                    });
                }
                for (Future<?> job : jobs) job.get(5, TimeUnit.SECONDS);
                assertFalse(gate.authorized(next, true));
                assertFalse(gate.leaseActive(1000));
                assertFalse(gate.claimFinalization());
                assertTrue(gate.confirm(next, 1000));
                assertTrue(gate.authorized(next, true));
            }
        } finally { pool.shutdownNow(); }
    }
}
