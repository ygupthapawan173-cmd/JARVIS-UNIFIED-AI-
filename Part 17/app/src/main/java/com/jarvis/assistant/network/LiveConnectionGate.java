package com.jarvis.assistant.network;

/** Monotonic attempt identity and legal transport transitions. No payloads or credentials. */
final class LiveConnectionGate {
    private enum Phase { TERMINAL, CONNECTING, CONFIGURING, READY, CLOSING }
    private long epoch;
    private Phase phase = Phase.TERMINAL;

    synchronized long begin() {
        epoch++;
        phase = Phase.CONNECTING;
        return epoch;
    }

    synchronized long epoch() { return epoch; }
    synchronized boolean isReady() { return phase == Phase.READY; }
    synchronized boolean isTerminal(long value) { return epoch == value && phase == Phase.TERMINAL; }
    synchronized boolean isPending(long value) {
        return epoch == value && (phase == Phase.CONNECTING || phase == Phase.CONFIGURING);
    }
    synchronized boolean acceptsMessages(long value) {
        return epoch == value && (phase == Phase.CONFIGURING || phase == Phase.READY);
    }

    synchronized boolean socketOpened(long value) {
        if (epoch != value || phase != Phase.CONNECTING) return false;
        phase = Phase.CONFIGURING;
        return true;
    }

    synchronized boolean ready(long value) {
        if (epoch != value || phase != Phase.CONFIGURING) return false;
        phase = Phase.READY;
        return true;
    }

    synchronized boolean closing(long value) {
        if (epoch != value || phase == Phase.TERMINAL || phase == Phase.CLOSING) return false;
        phase = Phase.CLOSING;
        return true;
    }

    synchronized boolean terminate(long value) {
        if (epoch != value || phase == Phase.TERMINAL) return false;
        phase = Phase.TERMINAL;
        return true;
    }

    synchronized void invalidate() {
        epoch++;
        phase = Phase.TERMINAL;
    }
}
