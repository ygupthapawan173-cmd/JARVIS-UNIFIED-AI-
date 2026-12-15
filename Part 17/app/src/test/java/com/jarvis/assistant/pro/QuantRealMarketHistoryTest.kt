package com.jarvis.assistant.pro

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in network fixture test. Standard APK tests never access the network. */
class QuantRealMarketHistoryTest {
    @Test fun evaluatePublicSpotHistory() {
        val directory=System.getenv("QUANT_REAL_HISTORY_DIR")
        assumeTrue(!directory.isNullOrBlank())
        val dir=File(requireNotNull(directory))
        val reports=JSONArray()
        for(symbol in listOf("BTCUSDT","ETHUSDT","SOLUSDT")){
            val fixture=JSONObject(File(dir,"$symbol.json").readText())
            assertEquals(symbol,fixture.getString("symbol"))
            assertEquals("binance_public_spot_klines",fixture.getString("source"))
            val captured=fixture.getLong("captured_at_ms")
            val bars=QuantNativeCore.parse(fixture.getJSONArray("candles").toString(),"1h",captured)
            assertTrue(bars.size in 299..300)
            val report=QuantNativeCore.report(symbol,bars,"1h")
            val forecast=report.getJSONObject("model_forecast")
            val baseline=report.getJSONObject("forecast_benchmark")
            val evaluation=report.getJSONObject("scenario_evaluation")
            assertEquals(24,forecast.getInt("samples"))
            for(key in listOf("mae","persistence_mae","direction_accuracy")){
                val v=forecast.getDouble(key)
                assertTrue(v.isFinite() && v>=0.0)
            }
            assertTrue(forecast.getDouble("direction_accuracy") in 0.0..1.0)
            assertTrue(forecast.getDouble("empirical_residual_low")<=forecast.getDouble("empirical_residual_high"))
            assertEquals(baseline.getDouble("persistence_mae"),forecast.getDouble("persistence_mae"),1e-7)
            val counts=evaluation.getJSONObject("counts")
            assertEquals(evaluation.getInt("windows"),counts.keys().asSequence().sumOf{counts.getInt(it)})
            assertEquals((bars.size-60)/6,evaluation.getInt("windows"))
            assertFalse(evaluation.getBoolean("prospective_accuracy_verified"))
            assertFalse(report.getBoolean("orders_enabled"))
            val gate=forecast.getJSONObject("quality_gate")
            assertFalse(gate.getBoolean("prospective_accuracy_verified"))
            if(gate.getString("status")=="persistence_no_validated_edge") {
                assertEquals(bars.last().close,gate.getDouble("selected_estimate"),1e-9)
            } else {
                assertTrue(gate.getDouble("relative_skill")>=QuantForecastGate.MIN_RELATIVE_SKILL)
                assertEquals(forecast.getDouble("next_bar_estimate"),gate.getDouble("selected_estimate"),1e-9)
            }
            val mae=forecast.getDouble("mae")
            val persistence=forecast.getDouble("persistence_mae")
            reports.put(JSONObject().put("symbol",symbol).put("closed_bars",bars.size)
                .put("first_closed_at_ms",bars.first().at).put("last_closed_at_ms",bars.last().at)
                .put("capture_at_ms",captured).put("issued_at_ms",System.currentTimeMillis())
                .put("target_close_at_ms",bars.last().at+3600000L).put("forecast",forecast)
                .put("persistence_relative_skill",if(persistence>0) 1-mae/persistence else JSONObject.NULL)
                .put("scenario_evaluation",evaluation))
        }
        val summary=JSONObject().put("status","retrospective_public_market_validation")
            .put("interval","1h").put("prospective_accuracy_verified",false)
            .put("inference_backend","kotlin_reference").put("reports",reports)
        File(dir,"evaluation.json").writeText(summary.toString(2))
        println(summary.toString(2))
    }
}
