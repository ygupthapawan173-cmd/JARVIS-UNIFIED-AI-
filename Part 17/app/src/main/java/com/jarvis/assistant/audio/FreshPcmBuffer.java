package com.jarvis.assistant.audio;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/** Bounded, capture-time-limited PCM queue. Identity tokens prevent cross-attempt replay. */
public final class FreshPcmBuffer {
    public static final long MAX_AGE_MS = 1500L;
    public static final int MAX_BYTES = 48000; // 1.5 seconds of 16 kHz mono PCM16.
    public static final int MAX_FRAMES = 75;

    public static final class Frame {
        public final byte[] pcm;
        public final long capturedAt;
        private Frame(byte[] pcm, long capturedAt) {
            this.pcm = pcm;
            this.capturedAt = capturedAt;
        }
    }

    private final ArrayDeque<Frame> frames = new ArrayDeque<>();
    private Object token;
    private int bytes;

    public static boolean isFresh(long capturedAt, long now) {
        return capturedAt >= 0 && now >= capturedAt && now - capturedAt <= MAX_AGE_MS;
    }

    public synchronized void open(Object newToken) {
        discard();
        token = newToken;
    }

    public synchronized boolean offer(Object expected, byte[] pcm, long capturedAt, long now) {
        if (expected == null || expected != token || pcm == null || pcm.length == 0 ||
            pcm.length > MAX_BYTES || !isFresh(capturedAt, now)) return false;
        prune(now);
        while (!frames.isEmpty() && (bytes + pcm.length > MAX_BYTES || frames.size() >= MAX_FRAMES)) {
            bytes -= frames.removeFirst().pcm.length;
        }
        frames.addLast(new Frame(pcm.clone(), capturedAt));
        bytes += pcm.length;
        return true;
    }

    public synchronized List<Frame> drain(Object expected, long now) {
        if (expected == null || expected != token) return Collections.emptyList();
        prune(now);
        if (frames.isEmpty()) return Collections.emptyList();
        List<Frame> result = new ArrayList<>(frames);
        discard();
        return result;
    }

    /** Closing even an empty startup queue prevents a late capture from reopening it. */
    public synchronized List<Frame> drainAndClose(Object expected, long now) {
        if (expected == null || expected != token) return Collections.emptyList();
        List<Frame> result = drain(expected, now);
        close();
        return result;
    }

    public synchronized void discard() {
        frames.clear();
        bytes = 0;
    }

    public synchronized void close() {
        discard();
        token = null;
    }

    private void prune(long now) {
        Iterator<Frame> it = frames.iterator();
        while (it.hasNext()) {
            Frame frame = it.next();
            if (!isFresh(frame.capturedAt, now)) {
                bytes -= frame.pcm.length;
                it.remove();
            }
        }
    }
}
