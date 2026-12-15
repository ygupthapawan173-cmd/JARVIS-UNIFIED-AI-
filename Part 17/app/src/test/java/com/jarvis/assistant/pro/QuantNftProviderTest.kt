package com.jarvis.assistant.pro
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
class QuantNftProviderTest {
    private fun fixture()=JSONObject().put("id","test-collection").put("native_currency_symbol","ETH")
        .put("floor_price",JSONObject().put("native_currency",1.2))
        .put("volume_24h",JSONObject().put("native_currency",5))
        .put("one_day_sales",4).put("description","untrusted text")
    @Test fun snapshotValidation(){
        val r=requireNotNull(QuantNftProvider.parse(fixture(),"TEST-COLLECTION",1700000000000))
        assertEquals(1.2,r.getJSONObject("metrics").getDouble("floor_price_native"),1e-9)
        assertEquals(4,r.getJSONObject("metrics").getInt("sales_24h"))
        assertFalse(r.has("description"));assertFalse(r.has("as_of"))
        assertFalse(r.getBoolean("live_feed_verified"))
        assertNull(QuantNftProvider.parse(fixture(),"OTHER",1700000000000))
        assertNull(QuantNftProvider.parse(fixture().put("floor_price",JSONObject().put("native_currency",0)),"TEST-COLLECTION",1700000000000))
        assertNull(QuantNftProvider.collectionId("../secret"))
        assertNull(QuantNftProvider.collectionId("x?apikey=secret"))
    }
}
