package com.jarvis.assistant.network;

import org.junit.Test;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class LiveConnectionGateTest {
    @Test public void lifecycleOnlyAcceptsLegalTransitions() {
        LiveConnectionGate gate = new LiveConnectionGate();
        long e = gate.begin();
        assertTrue(gate.isPending(e));
        assertFalse(gate.ready(e));
        assertFalse(gate.acceptsMessages(e));
        assertTrue(gate.socketOpened(e));
        assertTrue(gate.acceptsMessages(e));
        assertTrue(gate.ready(e));
        assertFalse(gate.ready(e));
        assertFalse(gate.isPending(e));
        assertTrue(gate.isReady());
        assertTrue(gate.closing(e));
        assertFalse(gate.acceptsMessages(e));
        assertFalse(gate.isReady());
        assertTrue(gate.terminate(e));
        assertFalse(gate.terminate(e));
        assertTrue(gate.isTerminal(e));
    }

    @Test public void timeoutAndDisconnectInvalidateLateAcknowledgment() {
        LiveConnectionGate gate = new LiveConnectionGate();
        long old = gate.begin();
        assertTrue(gate.socketOpened(old));
        assertTrue(gate.terminate(old));
        long next = gate.begin();
        assertFalse(gate.ready(old));
        assertFalse(gate.terminate(old));
        assertTrue(gate.socketOpened(next));
        assertTrue(gate.ready(next));
        gate.invalidate();
        assertFalse(gate.acceptsMessages(next));
        assertFalse(gate.isReady());
        assertFalse(gate.terminate(next));
    }

    @Test public void staleCallbacksCannotRetireOrReviveFreshAttempt() throws Exception {
        LiveConnectionGate gate = new LiveConnectionGate();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            for (int round = 0; round < 100; round++) {
                long old = gate.begin();
                assertTrue(gate.socketOpened(old));
                assertTrue(gate.terminate(old));
                long next = gate.begin();
                Future<?>[] jobs = new Future<?>[4];
                for (int w = 0; w < jobs.length; w++) {
                    jobs[w] = pool.submit(() -> {
                        for (int j = 0; j < 16; j++) {
                            assertFalse(gate.ready(old));
                            assertFalse(gate.closing(old));
                            assertFalse(gate.terminate(old));
                            assertFalse(gate.acceptsMessages(old));
                        }
                    });
                }
                assertTrue(gate.socketOpened(next));
                assertTrue(gate.ready(next));
                for (Future<?> job : jobs) job.get(5, TimeUnit.SECONDS);
                assertTrue(gate.isReady());
                assertTrue(gate.acceptsMessages(next));
            }
        } finally { pool.shutdownNow(); }
    }
}
