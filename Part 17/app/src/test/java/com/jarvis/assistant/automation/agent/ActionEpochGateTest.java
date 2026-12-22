package com.jarvis.assistant.automation.agent;

import org.junit.Test;
import java.util.concurrent.*;
import static org.junit.Assert.*;

public class ActionEpochGateTest {
    @Test public void oldActionsNeverRevive() throws Exception {
        ActionEpochGate gate = new ActionEpochGate();
        ExecutorService workers = Executors.newFixedThreadPool(4);
        try {
            for (int round = 0; round < 100; round++) {
                long old = gate.start();
                assertTrue(gate.permits(old));
                gate.cancel();
                assertFalse(gate.permits(old));
                Future<?>[] futures = new Future<?>[4];
                for (int w = 0; w < futures.length; w++) {
                    futures[w] = workers.submit(() -> {
                        for (int j = 0; j < 16; j++) assertFalse(gate.permits(old));
                    });
                }
                long next = gate.start();
                for (Future<?> future : futures) future.get(5, TimeUnit.SECONDS);
                assertTrue(gate.permits(next));
                assertFalse(gate.permits(old));
            }
        } finally {
            workers.shutdownNow();
        }
    }
}
