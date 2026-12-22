package com.jarvis.assistant.audio;

/** Owns verification, a fixed positive-match lease, and one-shot finalization for a local turn. */
public final class VoiceTurnGate {
    public static final long LEASE_MS = 120_000L;
    private long turn;
    private long matchedAt = -1;
    private long pendingFinalization = -1;
    private boolean verified;
    private boolean sealed;
    private boolean finalized;
    private static final int MAX_ACTIONS = 64;
    private final java.util.Set<String> claimedActions = new java.util.HashSet<>();

    public enum ActionClaim { CLAIMED, DUPLICATE, UNAUTHORIZED, CAPACITY }

    /** Reserve a simple action before dispatch, never release it after an uncertain outcome. */
    public synchronized ActionClaim claimAction(long expected, boolean ownerRequired, String key) {
        if (expected != turn || (!verified && ownerRequired)) return ActionClaim.UNAUTHORIZED;
        if (key == null) return ActionClaim.CLAIMED; // Intentional autonomous steps are not deduplicated.
        if (claimedActions.contains(key)) return ActionClaim.DUPLICATE;
        if (claimedActions.size() >= MAX_ACTIONS) return ActionClaim.CAPACITY;
        claimedActions.add(key);
        return ActionClaim.CLAIMED;
    }

    public synchronized long begin(boolean trustedInput, boolean inheritLease, long now) {
        turn++;
        claimedActions.clear();
        verified = trustedInput || (inheritLease && leaseActive(now));
        sealed = false;
        finalized = false;
        pendingFinalization = -1;
        return turn;
    }

    public synchronized long current() { return turn; }
    public synchronized boolean isCurrent(long expected) { return turn == expected; }
    public synchronized boolean isVerified() { return verified; }
    public synchronized boolean isSealed(long expected) { return expected == turn && sealed; }
    public synchronized boolean authorized(long expected, boolean ownerRequired) {
        return expected == turn && (!ownerRequired || verified);
    }

    public synchronized boolean confirm(long expected, long now) {
        if (expected != turn || sealed || now < 0) return false;
        verified = true;
        matchedAt = now;
        return true;
    }

    /** A real wake voice match can carry to the next active conversation. */
    public synchronized void recordWakeMatch(long now) {
        if (now >= 0) matchedAt = now;
    }

    public synchronized boolean leaseActive(long now) {
        return matchedAt >= 0 && now >= matchedAt && now - matchedAt < LEASE_MS;
    }

    public synchronized boolean inheritLease(long expected, long now) {
        if (expected != turn || sealed || !leaseActive(now)) return false;
        verified = true;
        return true; // Never renew the lease without a new positive match.
    }

    public synchronized void clearLease() { matchedAt = -1; }

    public synchronized boolean deny(long expected) {
        if (expected != turn || sealed || verified) return false;
        sealed = true;
        return true;
    }

    public synchronized boolean seal(long expected) {
        if (expected != turn) return false;
        sealed = true;
        return true;
    }

    public synchronized void cancelFinalization() { pendingFinalization = -1; }
    public synchronized boolean requestFinalization(long expected) {
        if (expected != turn || finalized) return false;
        pendingFinalization = expected;
        return true;
    }
    public synchronized boolean claimFinalization() {
        if (pendingFinalization != turn || finalized) return false;
        pendingFinalization = -1;
        finalized = true;
        return true;
    }
}
