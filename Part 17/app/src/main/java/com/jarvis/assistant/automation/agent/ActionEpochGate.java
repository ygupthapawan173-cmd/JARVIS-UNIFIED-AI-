package com.jarvis.assistant.automation.agent;

/** A cancellation and its generation change are one atomic state transition. */
public final class ActionEpochGate {
    private long generation;
    private boolean cancelled;

    public synchronized long currentGeneration() {
        return generation;
    }

    public synchronized void cancel() {
        generation++;
        cancelled = true;
    }

    public synchronized long start() {
        generation++;
        cancelled = false;
        return generation;
    }

    public synchronized boolean permits(long expectedGeneration) {
        return !cancelled && generation == expectedGeneration;
    }
}
