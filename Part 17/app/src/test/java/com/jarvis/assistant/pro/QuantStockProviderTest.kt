package com.jarvis.assistant.pro
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDate
import java.time.ZoneId
class QuantStockProviderTest {
    private val start=LocalDate.parse("2025-01-01")
    private val now=start.plusDays(80).atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    private fun fixture(symbol:String="SBIN",mic:String="XNSE",type:String="Common Stock"):JSONObject {
        val a=JSONArray()
        repeat(81){i->val p=100.0+i*.2;a.put(JSONObject().put("datetime",start.plusDays(i.toLong()).toString())
            .put("open",p).put("high",p+1).put("low",p-1).put("close",p+.1).put("volume",100))}
        return JSONObject().put("status","ok").put("meta",JSONObject().put("symbol",symbol)
            .put("currency","INR").put("mic_code",mic).put("interval","1day").put("type",type)).put("values",a)
    }
    @Test fun dailyOnlyAndIdentity(){
        val r=requireNotNull(QuantStockProvider.parse(fixture(),"NSE","SBIN",now))
        assertEquals(start.plusDays(79).toString(),r.getString("session_date"))
        assertFalse(r.getBoolean("live_feed_verified"))
        assertFalse(r.has("as_of"))
        assertEquals("stock",r.getString("instrument_type"))
        assertNotNull(QuantStockProvider.parse(fixture(mic="XBOM"),"BSE","SBIN",now))
        assertNull(QuantStockProvider.parse(fixture(),"BSE","SBIN",now))
        assertNull(QuantStockProvider.parse(fixture(),"NSE","RELIANCE",now))
        assertNull(QuantStockProvider.parse(fixture(),"NSE","SBIN",now-86400000L))
        assertNull(QuantStockProvider.parse(fixture("BANKNIFTY",type="Common Stock"),"NSE","BANKNIFTY",now))
        assertEquals("index",requireNotNull(QuantStockProvider.parse(fixture("BANKNIFTY",type="Index"),"NSE","BANKNIFTY",now)).getString("instrument_type"))
    }
}
