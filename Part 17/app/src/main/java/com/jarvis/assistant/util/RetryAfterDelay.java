package com.jarvis.assistant.util;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/** Reads an HTTP Retry-After delay, bounded to the existing one-day cooldown budget. */
final class RetryAfterDelay {
    private static final long MAX_MS = 86_400_000L;

    private RetryAfterDelay() {}

    static long millis(String header, long nowMs) {
        if (header == null) return 0L;
        String value = header.trim();
        if (value.isEmpty()) return 0L;
        try {
            long seconds = Long.parseLong(value);
            return Math.min(MAX_MS / 1000L, Math.max(0L, seconds)) * 1000L;
        } catch (NumberFormatException ignored) {
            // An oversized, otherwise valid decimal delay is still a request to wait.
            if (value.chars().allMatch(c -> c >= '0' && c <= '9')) return MAX_MS;
        }
        try {
            long deadlineMs = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant().toEpochMilli();
            if (deadlineMs <= nowMs) return 0L;
            long delta = Math.subtractExact(deadlineMs, nowMs);
            return Math.min(MAX_MS, delta);
        } catch (java.time.DateTimeException | ArithmeticException ignored) {
            return 0L;
        }
    }
}
