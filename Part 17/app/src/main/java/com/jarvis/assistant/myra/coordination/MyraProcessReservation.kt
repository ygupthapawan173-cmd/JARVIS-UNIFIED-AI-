package com.jarvis.assistant.myra.coordination

/**
 * The existing legacy recorder and reconnect jobs lack complete teardown evidence.
 * Once legacy voice has run, do not allow experimental MYRA until process restart.
 * Ordinary JARVIS operation remains available whenever MYRA does not own the reservation.
 */
internal class MyraReservationState {
    private var sequence = 0L
    private var owner: Long? = null
    private var legacyUsed = false

    @Synchronized fun eligible(): Boolean = !legacyUsed && owner == null
    @Synchronized fun markLegacyUse(): Boolean {
        if (owner != null) return false
        legacyUsed = true
        return true
    }
    @Synchronized fun acquire(): Long? {
        if (legacyUsed || owner != null) return null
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

/** Retained across foreground service recreation until actual release or process termination. */
internal object MyraProcessReservation {
    private val state = MyraReservationState()
    fun eligible() = state.eligible()
    fun markLegacyUse() = state.markLegacyUse()
    fun acquire() = state.acquire()
    fun held(ticket: Long) = state.held(ticket)
    fun busy() = state.busy()
    fun release(ticket: Long) = state.release(ticket)
}
