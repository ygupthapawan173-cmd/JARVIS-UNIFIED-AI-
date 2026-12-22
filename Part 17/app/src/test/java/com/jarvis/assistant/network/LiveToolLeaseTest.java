package com.jarvis.assistant.network;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public class LiveToolLeaseTest {
    @Test public void roundTripAndOneShot() {
        LiveToolLease gate = new LiveToolLease();
        gate.open(1);
        String ticket = gate.register(1, "provider-1", "torch");
        assertNotNull(ticket);
        assertNotEquals("provider-1", ticket);
        assertFalse(gate.isCurrent(1, ticket, "volume"));
        assertNull(gate.claim(1, ticket, "volume"));
        assertTrue(gate.isCurrent(1, ticket, "torch"));
        assertEquals("provider-1", gate.claim(1, ticket, "torch"));
        assertNull(gate.claim(1, ticket, "torch"));
    }

    @Test public void oldEpochAndOtherSocketCannotRespond() {
        LiveToolLease first = new LiveToolLease(), second = new LiveToolLease();
        first.open(1); second.open(1);
        String old = first.register(1, "same-id", "torch");
        String other = second.register(1, "same-id", "torch");
        assertNotEquals(old, other);
        assertNull(second.claim(1, old, "torch"));
        first.close(1); first.open(2);
        String next = first.register(2, "same-id", "torch");
        first.close(1); // delayed callback must not invalidate new connection
        assertNull(first.claim(2, old, "torch"));
        assertNull(first.register(1, "late", "torch"));
        assertEquals("same-id", first.claim(2, next, "torch"));
        assertEquals("same-id", second.claim(1, other, "torch"));
    }

    @Test public void closeAndBoundedPending() {
        LiveToolLease gate = new LiveToolLease();
        gate.open(5);
        String first = gate.register(5, "", "torch");
        for (int i=1; i<LiveToolLease.MAX_PENDING; i++) assertNotNull(gate.register(5, "id"+i, "torch"));
        assertNull(gate.register(5, "overflow", "torch"));
        assertEquals("", gate.claim(5, first, "torch"));
        String next = gate.register(5, "next", "torch");
        assertNotNull(next);
        gate.close(5);
        assertFalse(gate.isCurrent(5, next, "torch"));
        assertNull(gate.register(5, "after-close", "torch"));
    }

    @Test public void concurrentClaimOnlyOneWinner() throws Exception {
        LiveToolLease gate = new LiveToolLease();
        gate.open(9);
        String ticket = gate.register(9, "provider", "torch");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        AtomicInteger wins = new AtomicInteger();
        try {
            Future<?>[] tasks = new Future<?>[128];
            for (int i=0; i<tasks.length; i++) tasks[i] = pool.submit(() -> {
                if (gate.claim(9, ticket, "torch") != null) wins.incrementAndGet();
            });
            for (Future<?> task : tasks) task.get(5, TimeUnit.SECONDS);
            assertEquals(1, wins.get());
        } finally { pool.shutdownNow(); }
    }
}
