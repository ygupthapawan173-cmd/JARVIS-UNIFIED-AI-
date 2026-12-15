package com.jarvis.assistant.pro
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.io.File
class QuantPublicNftTest {
    @Test fun fixedKeylessEndpoint(){
        val req=requireNotNull(QuantPublicNft.request("MAD_LADS"))
        assertEquals("https://api-mainnet.magiceden.dev/v2/collections/mad_lads/stats",req.url.toString())
        assertNull(req.header("Authorization"))
        assertNull(QuantPublicNft.request("../wallet"))
    }
    @Test fun strictSnapshot(){
        val raw=JSONObject().put("symbol","mad_lads").put("floorPrice",2500000000L).put("listedCount",10)
        val report=requireNotNull(QuantPublicNft.parse(raw,"MAD_LADS",1700000000000L))
        assertEquals(2.5,report.getJSONObject("metrics").getDouble("floor_price_native"),0.0)
        assertFalse(report.getBoolean("live_feed_verified"))
        assertFalse(report.getBoolean("orders_enabled"))
        assertNull(QuantPublicNft.parse(raw,"OTHER",1700000000000L))
        assertNull(QuantPublicNft.parse(raw.put("floorPrice",-1),"MAD_LADS",1700000000000L))
    }
    @Test fun actualPublicResponse(){
        val path=System.getenv("QUANT_PUBLIC_NFT_FIXTURE")
        org.junit.Assume.assumeTrue(!path.isNullOrBlank())
        val file=File(requireNotNull(path))
        val result=requireNotNull(QuantPublicNft.parse(JSONObject(file.readText()),"MAD_LADS",System.currentTimeMillis()))
        println(result.toString())
    }
}
