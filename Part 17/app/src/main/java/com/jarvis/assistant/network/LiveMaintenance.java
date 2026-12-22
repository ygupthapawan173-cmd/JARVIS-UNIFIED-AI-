package com.jarvis.assistant.network;

import java.util.Locale;
import java.util.regex.Pattern;

/** Provider signals that permit a normal reconnect, without relaxing quota cooldowns. */
public final class LiveMaintenance {
    private static final Pattern DURATION = Pattern.compile("[0-9]{1,8}(\\.[0-9]{1,9})?s");
    private LiveMaintenance() {}

    /** Returns a bounded delay in milliseconds or -1 for an unrecognized wire duration. */
    public static long goAwayDelayMillis(String timeLeft, long fallbackMs) {
        if (timeLeft == null || !DURATION.matcher(timeLeft).matches() || fallbackMs < 0) return -1L;
        double seconds;
        try { seconds = Double.parseDouble(timeLeft.substring(0, timeLeft.length() - 1)); }
        catch (NumberFormatException ignored) { return -1L; }
        if (!Double.isFinite(seconds)) return -1L;
        long deadlineMs = (long) Math.min((double) fallbackMs + 500.0, seconds * 1000.0);
        return Math.min(fallbackMs, Math.max(0L, deadlineMs - 500L));
    }

    public static boolean isInactivityClose(int code, String reason) {
        if (code != 1008 || reason == null) return false;
        return reason.trim().toLowerCase(Locale.ROOT).startsWith("session closed due to client inactivity");
    }
}
