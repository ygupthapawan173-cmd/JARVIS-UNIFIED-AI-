package com.jarvis.assistant.audio;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.jarvis.assistant.audio.VoiceTurnGate.ActionClaim.*;

public class TurnActionClaimTest {
    @Test public void interleavedDuplicatesAndNewTurns() {
        VoiceTurnGate gate = new VoiceTurnGate();
        long turn = gate.begin(false, false, 0);
        assertEquals(UNAUTHORIZED, gate.claimAction(turn, true, "volume:up"));
        assertTrue(gate.confirm(turn, 1));
        assertEquals(CLAIMED, gate.claimAction(turn, true, "volume:up"));
        assertEquals(CLAIMED, gate.claimAction(turn, true, "flash:true"));
        assertEquals(DUPLICATE, gate.claimAction(turn, true, "volume:up"));
        assertTrue(gate.seal(turn));
        assertEquals(DUPLICATE, gate.claimAction(turn, true, "volume:up"));
        long next = gate.begin(true, false, 2);
        assertEquals(UNAUTHORIZED, gate.claimAction(turn, false, "volume:up"));
        assertEquals(CLAIMED, gate.claimAction(next, true, "volume:up"));
        assertEquals(DUPLICATE, gate.claimAction(next, true, "volume:up"));
        assertEquals(CLAIMED, gate.claimAction(next, true, null));
        assertEquals(CLAIMED, gate.claimAction(next, true, null));
    }

    @Test public void boundedWithoutEvictingPreviouslyClaimedActions() {
        VoiceTurnGate gate = new VoiceTurnGate();
        long turn = gate.begin(true, false, 0);
        for (int i = 0; i < 64; i++) assertEquals(CLAIMED, gate.claimAction(turn, true, "k" + i));
        assertEquals(CAPACITY, gate.claimAction(turn, true, "new"));
        assertEquals(DUPLICATE, gate.claimAction(turn, true, "k0"));
    }

    @Test public void concurrentRetransmissionsClaimExactlyOnce() throws Exception {
        VoiceTurnGate gate = new VoiceTurnGate();
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            for (int round = 0; round < 100; round++) {
                long old = gate.begin(true, false, round);
                long current = gate.begin(true, false, round);
                AtomicInteger accepted = new AtomicInteger();
                Future<?>[] jobs = new Future<?>[4];
                for (int w = 0; w < jobs.length; w++) {
                    jobs[w] = pool.submit(() -> {
                        for (int i = 0; i < 16; i++) {
                            assertEquals(UNAUTHORIZED, gate.claimAction(old, true, "flash:true"));
                            VoiceTurnGate.ActionClaim claim = gate.claimAction(current, true, "flash:true");
                            if (claim == CLAIMED) accepted.incrementAndGet();
                            else assertEquals(DUPLICATE, claim);
                        }
                    });
                }
                for (Future<?> job : jobs) job.get(5, TimeUnit.SECONDS);
                assertEquals(1, accepted.get());
            }
        } finally { pool.shutdownNow(); }
    }
}
