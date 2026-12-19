package com.jarvis.assistant.ui.part12;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class VoiceMatchStartupTest {
    @Test public void successfulStartLeavesRecordWithCaptureLoop() {
        AtomicInteger cleanups = new AtomicInteger();
        assertTrue(VoiceMatchStartup.begin(() -> {}, () -> true, cleanups::incrementAndGet));
        assertEquals(0, cleanups.get());
    }

    @Test public void unsuccessfulRecordingStateReleasesRecord() {
        AtomicInteger cleanups = new AtomicInteger();
        assertFalse(VoiceMatchStartup.begin(() -> {}, () -> false, cleanups::incrementAndGet));
        assertEquals(1, cleanups.get());
    }

    @Test public void startFailureReleasesRecordAndPreservesException() {
        for (RuntimeException failure : new RuntimeException[]{
                new SecurityException("permission revoked"), new IllegalStateException("busy")}) {
            AtomicInteger cleanups = new AtomicInteger();
            try {
                VoiceMatchStartup.begin(() -> { throw failure; }, () -> {
                    fail("start did not succeed");
                    return true;
                }, cleanups::incrementAndGet);
                fail("expected start failure");
            } catch (RuntimeException actual) {
                assertSame(failure, actual);
            }
            assertEquals(1, cleanups.get());
        }
    }

    @Test public void recordingStateFailureAlsoReleasesRecord() {
        AtomicInteger cleanups = new AtomicInteger();
        IllegalStateException failure = new IllegalStateException("state unavailable");
        try {
            VoiceMatchStartup.begin(() -> {}, () -> { throw failure; }, cleanups::incrementAndGet);
            fail("expected state failure");
        } catch (IllegalStateException actual) {
            assertSame(failure, actual);
        }
        assertEquals(1, cleanups.get());
    }
}
