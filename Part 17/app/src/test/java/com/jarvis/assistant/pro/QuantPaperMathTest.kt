package com.jarvis.assistant.pro
import org.junit.Assert.*
import org.junit.Test
class QuantPaperMathTest {
    @Test fun paperReturnsAndFreshness() {
        assertEquals(10.0, QuantPaperMath.percent("LONG",100.0,110.0)!!,0.000001)
        assertEquals(-10.0, QuantPaperMath.percent("SHORT",100.0,110.0)!!,0.000001)
        assertNull(QuantPaperMath.percent("LONG",0.0,110.0))
        assertTrue(QuantPaperMath.fresh(500,400,600))
        assertFalse(QuantPaperMath.fresh(300,400,600))
        assertFalse(QuantPaperMath.fresh(500,400,200000))
        assertFalse(QuantPaperMath.thresholdState("UNVERIFIED / STALE"))
        assertTrue(QuantPaperMath.thresholdState("AT OR ABOVE TARGET LEVEL"))
    }
}
