package com.jarvis.assistant.network

import kotlinx.coroutines.CompletableDeferred

/** Only transient transport retries can be expedited. Never wake a quota cooldown. */
internal class LiveRecovery {
    private var failures=0
    private var waiting:CompletableDeferred<Unit>?=null

    @Synchronized fun arm():Pair<Long,CompletableDeferred<Unit>> {
        val delayMs=minOf(30_000L,1000L shl failures)
        failures=minOf(failures+1,5)
        val signal=CompletableDeferred<Unit>()
        waiting=signal
        return delayMs to signal
    }
    @Synchronized fun expedite()=waiting?.complete(Unit) == true
    @Synchronized fun claim(signal:CompletableDeferred<Unit>):Boolean {
        if(waiting !== signal) return false
        waiting=null
        return true
    }
    @Synchronized fun clearPending() { waiting = null }
    @Synchronized fun reset(){
        waiting=null
        failures=0
    }
}
