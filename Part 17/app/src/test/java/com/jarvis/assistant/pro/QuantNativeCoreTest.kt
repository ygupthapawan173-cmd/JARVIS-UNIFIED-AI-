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
    @Test fun excludesOpenCandle() {
        val bars=QuantNativeCore.parse(fixture().toString(),"1h",start+79*step+100)
        assertEquals(79,bars.size)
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
