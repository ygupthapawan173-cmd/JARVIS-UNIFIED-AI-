package com.jarvis.assistant.pro
import org.junit.Test
import org.junit.Assert.*
class QuantScenarioEvaluationTest {
    private val s=QuantSignalResearch.Scenario("historical_scenario_unvalidated",100.0,90.0,110.0,2.0,"LONG",99.0,101.0,97.0,listOf(105.0,109.0,113.0))
    private fun b(i:Long,low:Double,high:Double)=QuantSignalResearch.Bar(i,(low+high)/2,high,low,(low+high)/2,10.0)
    @Test fun outcomes(){
        val entry=b(1,99.0,102.0)
        assertEquals("target_observed",QuantScenarioEvaluation.outcome(s,listOf(entry,b(2,102.0,106.0))))
        assertEquals("stop_observed",QuantScenarioEvaluation.outcome(s,listOf(entry,b(2,96.0,100.0))))
        assertEquals("ambiguous",QuantScenarioEvaluation.outcome(s,listOf(entry,b(2,96.0,106.0))))
        assertEquals("ambiguous",QuantScenarioEvaluation.outcome(s,listOf(b(1,99.0,106.0))))
        assertEquals("unresolved",QuantScenarioEvaluation.outcome(s,listOf(entry)))
        assertEquals("entry_not_observed",QuantScenarioEvaluation.outcome(s,listOf(b(1,106.0,110.0))))
        val short=s.copy(direction="SHORT",stop=103.0,targets=listOf(95.0))
        assertEquals("target_observed",QuantScenarioEvaluation.outcome(short,listOf(entry,b(2,94.0,98.0))))
    }
    @Test fun countsAllWindows(){
        val bars=(1L..84L).map { b(it,99.0,101.0) }
        val report=QuantScenarioEvaluation.evaluate(bars)
        assertEquals(4,report.getInt("windows"))
        assertEquals(4,report.getJSONObject("counts").getInt("no_setup"))
        assertTrue(report.isNull("target_fraction_among_resolved"))
        assertFalse(report.getBoolean("prospective_accuracy_verified"))
        assertEquals(0,QuantScenarioEvaluation.evaluate(bars.take(60)).getInt("windows"))
    }
}
