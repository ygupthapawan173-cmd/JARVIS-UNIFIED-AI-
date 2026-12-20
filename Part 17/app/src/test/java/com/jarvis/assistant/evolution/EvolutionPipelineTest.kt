package com.jarvis.assistant.evolution

import com.jarvis.assistant.pro.JvaPlugins
import com.jarvis.assistant.pro.NativeCandidate
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EvolutionPipelineTest {
    private val pipeline = EvolutionPipeline
    private val failure = Signal(10,Area.SEARCH,Outcome.ERROR)
    private val incident = List(3) { failure }

    @Test fun onlyActiveFailuresTrigger() {
        assertTrue(pipeline.issue(incident,16).actionable)
        assertFalse(pipeline.issue(incident,17).actionable)
        assertFalse(pipeline.issue(incident + List(2) { failure.copy(outcome=Outcome.OK) },10).actionable)
        assertFalse(pipeline.issue(incident.take(2) + failure.copy(outcome=Outcome.TIMEOUT),10).actionable)
    }

    @Test fun forecastNeedsRepeatedTransitions() {
        val pattern = (1..7).map { Signal(9, if (it%2 == 1) Area.CHAT else Area.MATH,Outcome.OK) }
        assertNull(pipeline.predict(pattern.take(5)))
        assertEquals(Area.MATH,pipeline.predict(pattern + incident))
    }

    @Test fun automaticSkillForGapPassesProductionValidator() {
        val summary = pipeline.issue(incident,10)
        val area = requireNotNull(summary.focus)
        assertFalse(pipeline.related(area,listOf("planner")))
        val draft = pipeline.skill(area,requireNotNull(summary.kind))
        val obj = JSONObject(draft)
        assertNull(JvaPlugins.validateLocalRevision(draft))
        assertFalse(obj.has("tools") || obj.has("html") || obj.has("python"))
        assertTrue(pipeline.related(area,listOf(obj.getString("id"))))
        for (a in Area.values()) {
            assertNull(JvaPlugins.validateLocalRevision(pipeline.skill(a,Outcome.UNANSWERED)))
            pipeline.target(a)?.let { assertTrue(NativeCandidate.isEditable(it)) }
        }
        assertNull(pipeline.target(Area.VOICE))
    }

    @Test fun parallelAgentsOverlapAndIsolateFailure() = runBlocking {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val answers = withTimeout(5000L) {
            pipeline.parallel<Int>(listOf(
                { first.complete(Unit); second.await(); 1 },
                { second.complete(Unit); first.await(); 2 },
                { error("offline") }
            ))
        }
        assertEquals(listOf(1,2,null),answers)
    }

    @Test fun revisionRestoresPreviousOnCorruptionOrException() {
        var value = "old"
        assertFalse(JvaPlugins.verifiedSwap({ value = "bad" },{ value == "new" },{ value = "old" }))
        assertEquals("old",value)
        assertFalse(JvaPlugins.verifiedSwap({ value = "partial"; error("disk") },{ true },{ value = "old" }))
        assertEquals("old",value)
        assertTrue(JvaPlugins.verifiedSwap({ value = "new" },{ value == "new" },{ error("unexpected") }))
    }

    @Test fun boundedRepairAndCandidateResume() {
        val diagnostic = "Failed step: Test and compile candidate without signing credentials"
        assertTrue(pipeline.canRetry(1,"failure",diagnostic))
        assertFalse(pipeline.canRetry(2,"failure",diagnostic))
        assertFalse(pipeline.canRetry(0,"cancelled",diagnostic))
        assertFalse(pipeline.canRetry(0,"failure","Dependency download failed"))
        val draft = NativeCandidate.draftFromEdits("a".repeat(40),listOf(
            NativeCandidate.Edit("ai/ChatEngine.kt","f".repeat(64),"before","after")))
        assertEquals(draft,pipeline.decode(draft.json))
        assertTrue(runCatching { pipeline.decode(draft.json.replace("ai/ChatEngine.kt","pro/NativeCandidate.kt")) }.isFailure)
    }
}
