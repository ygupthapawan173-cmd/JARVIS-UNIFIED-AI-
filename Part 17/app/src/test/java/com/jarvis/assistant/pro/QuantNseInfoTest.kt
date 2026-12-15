package com.jarvis.assistant.pro
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class QuantNseInfoTest {
    @Test fun fixedToolsAndStrictSchema(){
        val s=requireNotNull(QuantNseInfo.select("BANK NIFTY"))
        assertEquals("cm_get_index_quote",s.tool)
        assertEquals("NIFTY BANK",s.value)
        assertEquals("cm_get_stock_quote",QuantNseInfo.select("SBIN")?.tool)
        assertNull(QuantNseInfo.select("../tool"))
        val tool=JSONObject("""{"name":"cm_get_index_quote","inputSchema":{"type":"object","properties":{"indexName":{"type":"string"}},"required":["indexName"]}}""")
        assertEquals("NIFTY BANK",QuantNseInfo.args(s,tool).getString("indexName"))
        tool.getJSONObject("inputSchema").getJSONArray("required").put("another")
        assertTrue(runCatching{QuantNseInfo.args(s,tool)}.isFailure)
    }
    @Test fun errorsNotPresentedAsSuccessfulResponses(){
        assertTrue(runCatching{QuantNseInfo.checked(JSONObject("""{"jsonrpc":"2.0","id":5,"result":{}}"""),3)}.isFailure)
        assertTrue(runCatching{QuantNseInfo.display(JSONObject("""{"isError":true,"content":[]}"""))}.isFailure)
        val data=JSONObject("""{"content":[{"type":"text","text":"Informational fixture"}]}""")
        assertEquals("Informational fixture",QuantNseInfo.display(data))
    }
    @Test fun actualOfficialEndpoint() = runBlocking {
        org.junit.Assume.assumeTrue(System.getenv("QUANT_NSE_INFO_LIVE_TEST")=="1")
        for(symbol in listOf("SBIN","NIFTY 50","BANK NIFTY")){
            val response=QuantNseInfo.fetch(symbol)
            assertTrue(response.text.isNotBlank())
            assertEquals(QuantNseInfo.select(symbol),response.selection)
        }
    }
}
