package com.jarvis.assistant.network;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Transport-owned, bounded one-shot tickets. Never reuse provider IDs as local capabilities. */
final class LiveToolLease {
    static final int MAX_PENDING = 256;
    private long epoch;
    private boolean active;
    private final Map<String, Entry> pending = new HashMap<>();

    synchronized void open(long value) {
        epoch = value;
        pending.clear();
        active = true;
    }

    synchronized void close(long value) {
        if (epoch != value) return;
        active = false;
        pending.clear();
    }

    synchronized String register(long value, String providerId, String name) {
        if (!active || epoch != value || pending.size() >= MAX_PENDING) return null;
        String ticket;
        do { ticket = UUID.randomUUID().toString(); } while (pending.containsKey(ticket));
        pending.put(ticket, new Entry(providerId, name));
        return ticket;
    }

    synchronized boolean isCurrent(long value, String ticket, String name) {
        if (!active || epoch != value) return false;
        Entry entry = pending.get(ticket);
        return entry != null && entry.name.equals(name);
    }

    synchronized String claim(long value, String ticket, String name) {
        if (!isCurrent(value, ticket, name)) return null;
        return pending.remove(ticket).providerId;
    }

    private static final class Entry {
        final String providerId;
        final String name;
        Entry(String providerId, String name) {
            this.providerId = providerId;
            this.name = name;
        }
    }
}
