package com.jarvis.assistant.audio;

import java.util.List;
import java.util.concurrent.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class FreshPcmBufferTest {
    @Test public void boundedByTimeBytesAndFrameCount() {
        FreshPcmBuffer buffer = new FreshPcmBuffer();
        Object token = new Object();
        buffer.open(token);
        for (int i = 0; i < 100; i++) {
            byte[] frame = new byte[640];
            frame[0] = (byte) i;
            assertTrue(buffer.offer(token, frame, i * 20L, i * 20L));
        }
        List<FreshPcmBuffer.Frame> frames = buffer.drain(token, 1980L);
        assertEquals(75, frames.size());
        for (int i = 0; i < 75; i++) assertEquals(i + 25, frames.get(i).pcm[0]);
        assertTrue(buffer.drain(token, 1980L).isEmpty());
        assertFalse(buffer.offer(token, new byte[640], 0L, 1501L));
        assertFalse(buffer.offer(token, new byte[640], 2L, 1L));
        assertFalse(buffer.offer(token, new byte[48001], 0L, 0L));
        assertTrue(buffer.offer(token, new byte[32000], 2000L, 2000L));
        assertTrue(buffer.offer(token, new byte[32000], 2001L, 2001L));
        assertEquals(1, buffer.drain(token, 2001L).size());
    }

    @Test public void startupHandoffIsOneShotAndCopiesInput() {
        FreshPcmBuffer buffer = new FreshPcmBuffer();
        Object token = new Object();
        buffer.open(token);
        byte[] pcm = {17, 0};
        assertTrue(buffer.offer(token, pcm, 100, 100));
        pcm[0] = 0;
        List<FreshPcmBuffer.Frame> frames = buffer.drainAndClose(token, 110);
        assertEquals(1, frames.size());
        assertEquals(17, frames.get(0).pcm[0]);
        assertTrue(buffer.drainAndClose(token, 110).isEmpty());
        assertFalse(buffer.offer(token, pcm, 110, 110));
    }

    @Test public void expiredFramesAndPriorAttemptCannotReplay() throws Exception {
        FreshPcmBuffer buffer = new FreshPcmBuffer();
        ExecutorService workers = Executors.newFixedThreadPool(4);
        try {
            for (int round = 0; round < 100; round++) {
                Object old = new Object();
                Object next = new Object();
                buffer.open(old);
                assertTrue(buffer.offer(old, new byte[]{1}, 0L, 0L));
                buffer.close();
                buffer.open(next);
                Future<?>[] jobs = new Future<?>[4];
                for (int w = 0; w < jobs.length; w++) {
                    jobs[w] = workers.submit(() -> {
                        for (int j = 0; j < 16; j++) {
                            assertFalse(buffer.offer(old, new byte[]{1}, 100L, 100L));
                            assertTrue(buffer.drain(old, 100L).isEmpty());
                        }
                    });
                }
                assertTrue(buffer.offer(next, new byte[]{2}, 100L, 100L));
                for (Future<?> job : jobs) job.get(5, TimeUnit.SECONDS);
                List<FreshPcmBuffer.Frame> frames = buffer.drain(next, 101L);
                assertEquals(1, frames.size());
                assertEquals(2, frames.get(0).pcm[0]);
                assertTrue(buffer.offer(next, new byte[]{3}, 102L, 102L));
                assertTrue(buffer.drain(next, 1603L).isEmpty());
            }
        } finally { workers.shutdownNow(); }
    }
}
