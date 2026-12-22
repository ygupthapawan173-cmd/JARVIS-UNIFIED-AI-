package com.jarvis.assistant.util;

import java.util.EnumMap;
import java.util.Locale;

/** Process-local, bounded metrics. Never stores prompts, transcripts, keys or command arguments. */
public final class CoreDiagnostics {
    public enum Metric { LIVE_SETUP, LIVE_MESSAGE, COMMAND_EXECUTION }
    private static final Object LOCK = new Object();
    private static final EnumMap<Metric, Sample> samples = new EnumMap<>(Metric.class);
    private static final long MAX_MS = 3_600_000L;
    private static final long MAX_COUNT = 1_000_000L;

    private static final class Sample {
        long count, sumMs, maxMs;
    }

    private CoreDiagnostics() {}

    public static long start() { return System.nanoTime(); }

    public static void finish(Metric metric, long startNanos) {
        if (startNanos == 0L) return;
        long elapsedNanos = System.nanoTime() - startNanos;
        if (elapsedNanos >= 0L) record(metric, elapsedNanos / 1_000_000L);
    }

    public static void record(Metric metric, long elapsedMs) {
        if (metric == null || elapsedMs < 0L) return;
        long duration = Math.min(MAX_MS, elapsedMs);
        synchronized (LOCK) {
            Sample sample = samples.get(metric);
            if (sample == null || sample.count >= MAX_COUNT) {
                sample = new Sample();
                samples.put(metric, sample);
            }
            sample.count++;
            sample.sumMs += duration;
            sample.maxMs = Math.max(sample.maxMs, duration);
        }
    }

    public static String report() {
        synchronized (LOCK) {
            StringBuilder result = new StringBuilder();
            for (Metric metric : Metric.values()) {
                Sample sample = samples.get(metric);
                if (sample == null) continue;
                if (result.length() != 0) result.append('\n');
                result.append(String.format(Locale.ROOT, "%s: %d samples, avg %.1f ms, max %d ms",
                        metric.name(), sample.count, (double) sample.sumMs / sample.count, sample.maxMs));
            }
            return result.length() == 0 ? "No timing samples yet." : result.toString();
        }
    }

    public static void clear() {
        synchronized (LOCK) { samples.clear(); }
    }
}
