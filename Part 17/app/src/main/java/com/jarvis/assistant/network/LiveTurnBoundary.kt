package com.jarvis.assistant.network

/** One final callback per observed server turn. Generation completion is not turn completion. */
internal class LiveTurnBoundary {
    private var completed=false
    private var interrupted = false
    @Synchronized fun reset() { completed=false; interrupted=false }
    @Synchronized fun interrupt() { interrupted=true }
    @Synchronized fun acceptsOutput(): Boolean = !interrupted && !completed
    @Synchronized fun observeContent() { completed=false }
    @Synchronized fun finish(turnComplete:Boolean,endOfTurn:Boolean):Boolean {
        if (!turnComplete && !endOfTurn) return false
        if (interrupted) {
            interrupted = false
            completed = true
            return false
        }
        if (completed) return false
        completed=true
        return true
    }
}
