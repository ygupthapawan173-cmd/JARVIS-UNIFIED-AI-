package com.jarvis.assistant.pro

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class QuantNativeCoreTest {
    private val start = 1735689600000L
    private val step = 3600000L
    private fun fixture(count: Int = 80): JSONArray = JSONArray().apply {
        repeat(count) { i ->
            val p=100.0+i
            val at=start+i*step
            put(JSONArray().put(at).put(p).put(p+2).put(p-1).put(p+1).put(10).put(at+step-1))
        }
    }
    @Test fun chronologicalResearch() {
        val bars=QuantNativeCore.parse(fixture().toString(),"1h",start+80*step)
        val report=QuantNativeCore.report("BTCUSDT",bars,"1h")
        val m=report.getJSONObject("metrics")
        assertEquals(80,bars.size)
        assertEquals(180.0,m.getDouble("last_close"),1e-9)
        assertEquals(170.5,m.getDouble("sma20"),1e-9)
        assertEquals(155.5,m.getDouble("sma50"),1e-9)
        assertEquals(100.0,m.getDouble("rsi14_simple"),1e-9)
        assertFalse(report.getBoolean("orders_enabled"))
        assertEquals(0,report.getJSONArray("evidence").length())
        assertEquals(30,report.getJSONObject("paper_benchmark").getInt("evaluation_bars"))
        assertEquals(1,report.getJSONObject("paper_benchmark").getInt("trade_events"))
    }
    @Test fun flatForecastBaseline() {
        val result=QuantNativeCore.forecastBenchmark(List(80){100.0})
        assertEquals(24,result.getInt("samples"))
        assertEquals(0.0,result.getDouble("mae"),1e-9)
        assertEquals(0.0,result.getDouble("persistence_mae"),1e-9)
        assertEquals(1.0,result.getDouble("direction_accuracy"),1e-9)
        assertEquals("retrospective_baseline_not_ai",result.getString("status"))
    }
    @Test fun forecastUsesPreviousBarsOnly() {
        val closes=MutableList(80){100.0}
        closes[79]=120.0
        val result=QuantNativeCore.forecastBenchmark(closes)
        assertEquals(20.0/24,result.getDouble("mae"),1e-9)
        assertEquals(20.0/24,result.getDouble("persistence_mae"),1e-9)
        assertEquals(23.0/24,result.getDouble("direction_accuracy"),1e-9)
    }
    @Test fun excludesOpenCandle() {
        val bars=QuantNativeCore.parse(fixture().toString(),"1h",start+79*step+100)
        assertEquals(79,bars.size)
    }
    @Test(expected=IllegalArgumentException::class)
    fun rejectsFutureCandles() {
        QuantNativeCore.parse(fixture().toString(),"1h",start+78*step+100)
    }
    @Test(expected=IllegalArgumentException::class)
    fun rejectsGap() {
        val a=fixture()
        a.remove(10)
        QuantNativeCore.parse(a.toString(),"1h",start+80*step)
    }
    @Test(expected=IllegalArgumentException::class)
    fun rejectsStaleHistory() {
        QuantNativeCore.parse(fixture().toString(),"1h",start+90*step)
    }
    @Test(expected=IllegalArgumentException::class)
    fun rejectsInvalidOHLC() {
        val a=fixture()
        a.getJSONArray(0).put(2,1)
        QuantNativeCore.parse(a.toString(),"1h",start+80*step)
    }
}
