package com.jarvis.assistant.pro

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Native Android runtime checks, using synthetic deterministic inputs, not market skill tests. */
@RunWith(AndroidJUnit4::class)
class QuantAndroidRuntimeTest {
    @Test fun nativeOnnxScoringActuallyExecutes() {
        repeat(20) { i ->
            val x=doubleArrayOf(i*.001,-.04,.025)
            val w=doubleArrayOf(.12,-.23,.34)
            val bias=.005
            val expected=bias+(0..2).sumOf { x[it]*w[it] }
            val actual=QuantOnnxScorer.score(x,w,bias)
            assertNotNull("Android ONNX JNI returned no result",actual)
            assertEquals(expected,requireNotNull(actual),1e-6)
        }
    }
    @Test fun fullNativeReportUsesOnnxNotFallback() {
        val closes=(0 until 100).map { i -> 100.0+i*.1+kotlin.math.sin(i*.25) }
        val step=3600000L
        val bars=closes.mapIndexed { i,c ->
            QuantNativeCore.Bar(c-.1,c+.5,c-.5,c,100.0,1700000000000L+i*step)
        }
        val reference=QuantNativeCore.report("BTCUSDT",bars,"1h")
        val actual=QuantNativeCore.report("BTCUSDT",bars,"1h",QuantOnnxScorer::score)
        val m=actual.getJSONObject("model_forecast")
        assertEquals("onnx_cpu_ridge_parity_checked",m.getString("inference_backend"))
        assertEquals(reference.getJSONObject("model_forecast").getDouble("next_bar_estimate"),m.getDouble("next_bar_estimate"),1e-4)
        assertTrue(m.has("quality_gate"))
        assertFalse(actual.getBoolean("orders_enabled"))
        assertFalse(m.getJSONObject("quality_gate").getBoolean("prospective_accuracy_verified"))
    }
    @Test fun invalidNativeInputAndFallbackAreSafe() {
        assertNull(QuantOnnxScorer.score(doubleArrayOf(Double.NaN,0.0,0.0),doubleArrayOf(1.0,1.0,1.0),0.0))
        assertNull(QuantOnnxScorer.score(doubleArrayOf(1.0),doubleArrayOf(1.0,1.0,1.0),0.0))
        val report=QuantSignalJson.forecast(QuantSignalResearch.forecast(List(80){100.0}){_,_,_->null})
        assertEquals("kotlin_ridge",report.getString("inference_backend"))
        assertEquals("persistence_no_validated_edge",report.getJSONObject("quality_gate").getString("status"))
    }
}
