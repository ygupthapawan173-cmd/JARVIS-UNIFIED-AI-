package com.jarvis.assistant.myra.voice

internal fun liveChecks(): Int {
    var passed = 0
    fun test(body: () -> Unit) { body(); passed++ }
    test { val g = MyraLiveGate(); check(!g.canSend(0)); check(g.phase == LivePhase.IDLE) }
    test { val g = MyraLiveGate(); val t = g.begin(); check(t == 1L); check(!g.canSend(t)) }
    test { val g = MyraLiveGate(); val t = g.begin(); check(!g.ready(t)); check(g.opened(t)); check(!g.canSend(t)) }
    test { val g = MyraLiveGate(); val t = g.begin(); g.opened(t); check(g.ready(t)); check(g.canSend(t)) }
    test { val g = MyraLiveGate(); val t = g.begin(); check(!g.opened(t+1)); check(g.opened(t)); check(!g.opened(t)) }
    test { val g = MyraLiveGate(); g.begin(); check(runCatching { g.begin() }.isFailure) }
    test { val g = MyraLiveGate(); val t = g.begin(); g.opened(t); g.ready(t); check(g.stop(t)); check(!g.canSend(t)); check(!g.stop(t)) }
    test { val g = MyraLiveGate(); val t = g.begin(); g.stop(t); check(!g.opened(t)); check(!g.ready(t)); check(g.ended(t)) }
    test { val g = MyraLiveGate(); val t = g.begin(); g.ended(t); val next = g.begin(); check(next > t); check(!g.ended(t)); check(!g.opened(t)); check(g.opened(next)) }
    test { val g = MyraLiveGate(); val t = g.begin(); g.opened(t); g.ready(t); check(g.ended(t)); check(!g.canSend(t)); check(!g.ended(t)) }
    test { check(!MyraLiveGate.validPcm(0)); check(!MyraLiveGate.validPcm(1)); check(!MyraLiveGate.validPcm(6401)) }
    test { check(MyraLiveGate.validPcm(2)); check(MyraLiveGate.validPcm(3200)); check(MyraLiveGate.validPcm(6400)); check(!MyraLiveGate.validPcm(6402)) }
    return passed
}
