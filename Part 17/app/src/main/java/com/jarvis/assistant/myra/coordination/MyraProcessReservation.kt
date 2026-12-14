package com.jarvis.assistant.myra.coordination

/** Process-local reservation retained across service recreation until positive MYRA release. */
internal object MyraProcessReservation {
    private var sequence = 0L
    private var owner: Long? = null
    @Synchronized fun acquire(): Long? {
        if (owner != null) return null
        sequence = Math.addExact(sequence, 1L)
        owner = sequence
        return sequence
    }
    @Synchronized fun held(ticket: Long): Boolean = owner == ticket
    @Synchronized fun busy(): Boolean = owner != null
    @Synchronized fun release(ticket: Long): Boolean {
        if (owner != ticket) return false
        owner = null
        return true
    }
}
