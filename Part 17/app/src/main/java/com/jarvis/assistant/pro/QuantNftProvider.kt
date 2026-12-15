package com.jarvis.assistant.pro

import org.json.JSONObject
import java.time.Instant
import java.util.Locale

/** Historical parser retained for regression fixtures; no network or credential path. */
internal object QuantNftProvider {
    internal fun collectionId(raw:String):String? =
        raw.lowercase(Locale.ROOT).takeIf{Regex("[a-z0-9][a-z0-9-]{0,95}").matches(it)}
    /** Collection snapshot, not a quote for an individual token. No provider observation timestamp is assumed. */
    internal fun parse(data:JSONObject,symbol:String,retrievedAt:Long):JSONObject? = try {
        val id=requireNotNull(collectionId(symbol))
        require(data.getString("id")==id && retrievedAt>0)
        val currency=data.getString("native_currency_symbol")
        require(Regex("[A-Za-z0-9]{1,12}").matches(currency))
        val floor=data.getJSONObject("floor_price").getDouble("native_currency")
        require(floor.isFinite() && floor>0)
        val metrics=JSONObject().put("floor_price_native",floor)
        for((input,output) in listOf("volume_24h" to "volume_24h_native",
            "floor_price_24h_percentage_change" to "floor_change_24h_percent",
            "floor_price_7d_percentage_change" to "floor_change_7d_percent")){
            val n=data.optJSONObject(input)?.optDouble("native_currency") ?: Double.NaN
            if(n.isFinite() && (input!="volume_24h" || n>=0))metrics.put(output,n)
        }
        for((input,output) in listOf("one_day_sales" to "sales_24h","number_of_unique_addresses" to "unique_addresses","total_supply" to "total_supply")){
            val n=data.optDouble(input)
            if(n.isFinite() && n>=0 && n<=1e15 && n==kotlin.math.floor(n))metrics.put(output,n.toLong())
        }
        JSONObject().put("market","NFT").put("symbol",id)
            .put("currency",currency).put("source_route","coingecko_demo_collection_snapshot")
            .put("retrieved_at",Instant.ofEpochMilli(retrievedAt).toString())
            .put("provider_observation_timestamp_known",false)
            .put("status","collection_snapshot_freshness_unverified")
            .put("live_feed_verified",false).put("orders_enabled",false).put("metrics",metrics)
    } catch(_:Exception){null}
}
