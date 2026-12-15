package com.jarvis.assistant.pro
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
class QuantProviderStatusTest {
    @Test fun aliasesAndDiagnostics(){
        assertEquals("NIFTY50",QuantProviderStatus.normalize("NSE","Nifty 50"))
        assertEquals("BANKNIFTY",QuantProviderStatus.normalize("NSE","Bank Nifty"))
        assertEquals("NIFTY 50",QuantProviderStatus.normalize("BSE","Nifty 50"))
        assertEquals("rate_limited",QuantProviderStatus.http(429))
        assertEquals("credential_or_entitlement_rejected",QuantProviderStatus.http(403))
        val unavailable=QuantProviderStatus.diagnostic("NSE","SBIN","rate_limited","twelvedata_daily")
        assertEquals("research_unavailable",unavailable.getString("status"))
        assertFalse(unavailable.has("metrics"))
        assertFalse(unavailable.getBoolean("live_feed_verified"))
        val fallback=QuantProviderStatus.attachFallback(JSONObject().put("source_route","user_supplied_csv_unverified"),"rate_limited","twelvedata_daily")
        assertEquals("user_supplied_csv_unverified",fallback.getString("source_route"))
        assertEquals("rate_limited",fallback.getString("direct_provider_status"))
    }
}
