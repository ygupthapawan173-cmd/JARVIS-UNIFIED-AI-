package com.jarvis.assistant.myra.coordination

import org.junit.Test
import com.jarvis.assistant.myra.coordination.AssistantMode.*
import com.jarvis.assistant.myra.coordination.ModeEffect.*
import java.util.concurrent.CountDownLatch
import java.util.Collections
import kotlin.concurrent.thread

class ModeCoordinatorTest {
    @Test fun coordinatorRegression() {
    var passed = 0
    fun test(name: String, body: () -> Unit) { body(); passed++; println("PASS $name") }
    test("idle starts MYRA") { val c=AssistantModeCoordinator(); check(c.request(MYRA)==Start(MYRA,1)); check(c.snapshot().phase==ModePhase.STARTING) }
    test("same active mode is idempotent") { val c=AssistantModeCoordinator(JARVIS); check(c.request(JARVIS)==NoChange) }
    test("stop before start") { val c=AssistantModeCoordinator(JARVIS); check(c.request(MYRA)==Stop(JARVIS,1)); check(c.snapshot().owner==JARVIS); check(c.stopped(JARVIS,1)==Start(MYRA,1)) }
    test("acknowledged startup commits mode") { val c=AssistantModeCoordinator(); c.request(MYRA); check(c.started(MYRA,1)==NoChange); check(c.snapshot().phase==ModePhase.ACTIVE) }
    test("return to JARVIS") { val c=AssistantModeCoordinator(MYRA); check(c.request(JARVIS)==Stop(MYRA,1)); check(c.stopped(MYRA,1)==Start(JARVIS,1)); c.started(JARVIS,1); check(c.snapshot().owner==JARVIS) }
    test("reject reentrant request") { val c=AssistantModeCoordinator(JARVIS); c.request(MYRA); check(c.request(JARVIS)==Busy) }
    test("reject early start ack") { val c=AssistantModeCoordinator(JARVIS); c.request(MYRA); check(c.started(MYRA,1)==Stale) }
    test("wrong owner stop ack") { val c=AssistantModeCoordinator(JARVIS); c.request(MYRA); check(c.stopped(MYRA,1)==Stale) }
    test("wrong ticket stop ack") { val c=AssistantModeCoordinator(JARVIS); c.request(MYRA); check(c.stopped(JARVIS,0)==Stale) }
    test("duplicate stop ack") { val c=AssistantModeCoordinator(JARVIS); c.request(MYRA); c.stopped(JARVIS,1); check(c.stopped(JARVIS,1)==Stale) }
    test("stop timeout blocks new owner") { val c=AssistantModeCoordinator(JARVIS); c.request(MYRA); c.stopFailed(JARVIS,1); check(c.snapshot().blocked); check(c.request(MYRA)==Busy); check(c.snapshot().owner==JARVIS) }
    test("retry stop retains ticket") { val c=AssistantModeCoordinator(JARVIS); c.request(MYRA); c.stopFailed(JARVIS,1); check(c.retryStop()==Stop(JARVIS,1)); check(c.retryStop()==NoChange) }
    test("failed startup must clean up") { val c=AssistantModeCoordinator(); c.request(MYRA); check(c.startFailed(MYRA,1)==Stop(MYRA,1)); check(c.request(JARVIS)==Busy); check(c.stopped(MYRA,1)==NoChange); check(c.snapshot().phase==ModePhase.IDLE) }
    test("failed startup stale callback") { val c=AssistantModeCoordinator(); c.request(MYRA); c.startFailed(MYRA,1); check(c.started(MYRA,1)==Stale) }
    test("explicit shutdown") { val c=AssistantModeCoordinator(MYRA); check(c.request(null)==Stop(MYRA,1)); c.stopped(MYRA,1); check(c.snapshot().owner==null) }
    test("generation advances") { val c=AssistantModeCoordinator(); c.request(MYRA); c.started(MYRA,1); c.request(null); c.stopped(MYRA,2); check(c.request(JARVIS)==Start(JARVIS,3)); check(c.started(JARVIS,1)==Stale) }
    test("simultaneous requests allow one start") { val c=AssistantModeCoordinator(); val gate=CountDownLatch(1); val results=Collections.synchronizedList(mutableListOf<ModeEffect>()); val workers=listOf(JARVIS,MYRA).map { mode -> thread { gate.await(); results.add(c.request(mode)) } }; gate.countDown(); workers.forEach { it.join() }; check(results.count{it is Start}==1); check(results.count{it==Busy}==1) }
    test("verified JARVIS wake") { check(VerifiedWakeRouter.route("HEY  JARVIS",true,false)==JARVIS) }
    test("verified MYRA wake") { check(VerifiedWakeRouter.route("Hey MYRA",true,true)==MYRA) }
    test("MYRA disabled by default policy") { check(VerifiedWakeRouter.route("Hey MYRA",true,false)==null) }
    test("unverified wake rejected") { check(VerifiedWakeRouter.route("Hey MYRA",false,true)==null) }
    test("unrelated speech rejected") { check(VerifiedWakeRouter.route("tell me about hey myra",true,true)==null) }
    println("RESULT: $passed/22 passed")
    }
}
