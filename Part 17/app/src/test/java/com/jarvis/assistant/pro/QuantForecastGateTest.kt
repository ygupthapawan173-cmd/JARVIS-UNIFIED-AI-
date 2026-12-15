package com.jarvis.assistant.pro
import org.junit.Test
import org.junit.Assert.*
class QuantForecastGateTest {
    @Test fun weakAndInvalidModelsAbstain(){
        for((mae,base) in listOf(10.1 to 10.0,9.94 to 10.0,10.0 to 10.0,0.0 to 0.0,Double.NaN to 10.0)){
            val d=QuantForecastGate.choose(100.0,103.0,mae,base,24)
            assertEquals("persistence_no_validated_edge",d.status)
            assertEquals(100.0,d.selectedEstimate,0.0)
        }
        assertEquals("persistence_no_validated_edge",QuantForecastGate.choose(100.0,103.0,8.0,10.0,23).status)
        assertEquals("persistence_no_validated_edge",QuantForecastGate.choose(100.0,Double.NaN,8.0,10.0,24).status)
    }
    @Test fun researchOnlyWhenHistoricalSkillPasses(){
        val d=QuantForecastGate.choose(100.0,103.0,8.0,10.0,24)
        assertEquals("model_research_only",d.status)
        assertEquals(103.0,d.selectedEstimate,0.0)
        assertEquals(.2,d.relativeSkill!!,1e-9)
    }
    @Test fun reportRetainsRawDiagnostics(){
        val f=QuantSignalResearch.forecast(List(80){100.0})
        val json=QuantSignalJson.forecast(f)
        assertEquals(0.0,json.getDouble("mae"),0.0)
        val gate=json.getJSONObject("quality_gate")
        assertEquals("persistence_no_validated_edge",gate.getString("status"))
        assertFalse(gate.getBoolean("prospective_accuracy_verified"))
    }
}
