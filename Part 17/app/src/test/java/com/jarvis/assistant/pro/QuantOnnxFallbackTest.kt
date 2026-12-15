package com.jarvis.assistant.pro
import org.junit.Test
import org.junit.Assert.*
class QuantOnnxFallbackTest {
    @Test fun parityAndFallback(){
        val c=(0 until 80).map{100.0+it*.1}
        val plain=QuantSignalResearch.forecast(c)
        val matching=QuantSignalResearch.forecast(c){x,w,b->b+(0..2).sumOf{x[it]*w[it]}}
        assertEquals("onnx_cpu_ridge_parity_checked",matching.inferenceBackend)
        assertEquals(plain.nextEstimate,matching.nextEstimate,1e-8)
        for(bad in listOf(null,Double.NaN,999.0)){
            val fallback=QuantSignalResearch.forecast(c){_,_,_->bad}
            assertEquals("kotlin_ridge",fallback.inferenceBackend)
            assertEquals(plain.nextEstimate,fallback.nextEstimate,1e-8)
        }
        assertEquals(plain.mae,matching.mae,1e-10)
    }
}
