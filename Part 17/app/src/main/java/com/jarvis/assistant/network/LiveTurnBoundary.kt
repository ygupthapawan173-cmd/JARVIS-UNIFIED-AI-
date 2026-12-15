package com.jarvis.assistant.network

/** One final callback per observed server turn. Generation completion is not turn completion. */
internal class LiveTurnBoundary {
    private var completed=false
    @Synchronized fun reset() { completed=false }
    @Synchronized fun observeContent() { completed=false }
    @Synchronized fun finish(turnComplete:Boolean,endOfTurn:Boolean):Boolean {
        if ((!turnComplete && !endOfTurn) || completed) return false
        completed=true
        return true
    }
}
