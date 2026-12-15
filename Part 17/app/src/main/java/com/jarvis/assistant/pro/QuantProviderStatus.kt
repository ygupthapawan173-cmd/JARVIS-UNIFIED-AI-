package com.jarvis.assistant.pro

import org.json.JSONObject
import java.util.Locale

/** Fixed diagnostic vocabulary. No key, response body, URL or exception text leaves the provider. */
internal object QuantProviderStatus {
    fun normalize(market:String,raw:String):String {
        val s=raw.trim().uppercase(Locale.ROOT)
        return if(market=="NSE") when(s) {
            "NIFTY","NIFTY 50","NIFTY-50" -> "NIFTY50"
            "BANK NIFTY","BANK-NIFTY","NIFTY BANK","NIFTYBANK" -> "BANKNIFTY"
            else -> s
        } else s
    }
    fun http(code:Int):String=when(code){
        401,403 -> "credential_or_entitlement_rejected"
        404 -> "instrument_unavailable"
        429 -> "rate_limited"
        in 500..599 -> "provider_unavailable"
        else -> "request_rejected"
    }
    fun diagnostic(market:String,symbol:String,status:String,provider:String):JSONObject =
        JSONObject().put("market",market).put("symbol",symbol).put("status","research_unavailable")
            .put("provider_status",status).put("provider",provider)
            .put("live_feed_verified",false).put("orders_enabled",false)
    fun attachFallback(report:JSONObject,status:String,provider:String):JSONObject =
        report.put("direct_provider_status",status).put("direct_provider",provider)
}
