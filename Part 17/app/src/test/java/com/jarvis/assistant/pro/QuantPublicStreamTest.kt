package com.jarvis.assistant.pro
import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
class QuantPublicStreamTest {
    @Test fun validatesPublicTrade(){
        val now=1700000001000L
        val event=JSONObject().put("e","aggTrade").put("s","BTCUSDT").put("T",now-100)
            .put("E",now-90).put("a",42).put("p","100.5")
        assertEquals(100.5,requireNotNull(QuantPublicStream.parse(event.toString(),"BTCUSDT",now)).price,1e-9)
        assertNull(QuantPublicStream.parse(event.toString(),"ETHUSDT",now))
        assertNull(QuantPublicStream.parse(event.toString(),"BTCUSDT",now+121000))
        assertNull(QuantPublicStream.parse(event.put("p","NaN").toString(),"BTCUSDT",now))
        assertNull(QuantPublicStream.parse(event.put("p","100").put("T",now+1).toString(),"BTCUSDT",now))
    }
}
