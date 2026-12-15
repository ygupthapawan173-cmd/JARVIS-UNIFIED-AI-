package com.jarvis.assistant.pro
import org.junit.Test
class QuantBatch1SmokeTest {
    @Test fun smoke() {
        val bars=(0 until 80).map { i -> val p=100.0+i; QuantSignalResearch.Bar(i+1L,p,p+2,p-1,p+1,100.0) }
        val s=QuantSignalResearch.scenario(bars)
        check(s.direction=="LONG" && s.stop!!<s.entryLow!! && s.targets.size==3 && s.targets[0]>s.entryHigh!!)
        val flat=bars.map { it.copy(open=100.0,high=100.0,low=100.0,close=100.0) }
        check(QuantSignalResearch.scenario(flat).status=="no_historical_setup")
        val f=QuantSignalResearch.forecast(List(80){100.0})
        check(f.nextEstimate==100.0 && f.mae==0.0 && f.persistenceMae==0.0 && f.directionAccuracy==1.0)
        val g=QuantSignalResearch.forecast(List(79){100.0}+120.0)
        check(kotlin.math.abs(g.mae-20.0/24)<1e-9)
        check(runCatching { QuantSignalResearch.scenario(bars.reversed()) }.isFailure)
    }
}
