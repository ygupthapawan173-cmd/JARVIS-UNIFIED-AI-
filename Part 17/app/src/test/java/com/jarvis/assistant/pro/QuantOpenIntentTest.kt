package com.jarvis.assistant.pro
import org.junit.Assert.*
import org.junit.Test
class QuantOpenIntentTest {
    @Test fun explicitRequests() {
        assertTrue(QuantOpenIntent.matches("Open Trading Terminal"))
        assertTrue(QuantOpenIntent.matches("ట్రేడింగ్ డాష్బోర్డ్ చూపించు"))
        assertFalse(QuantOpenIntent.matches("Analyze bitcoin"))
        assertFalse(QuantOpenIntent.matches("Don't open trading terminal"))
        assertFalse(QuantOpenIntent.matches("ట్రేడింగ్ డాష్బోర్డ్ చూపించకు"))
    }
}
