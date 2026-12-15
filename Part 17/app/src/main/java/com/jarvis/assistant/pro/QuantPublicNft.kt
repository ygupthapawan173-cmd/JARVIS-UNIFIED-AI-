package com.jarvis.assistant.pro
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.time.Instant
import java.util.Locale

/** Public Solana collection statistics, only on explicit request. No wallet, key or order endpoints. */
internal object QuantPublicNft {
    private fun id(raw:String)=raw.lowercase(Locale.ROOT).takeIf{Regex("[a-z0-9][a-z0-9_-]{0,23}").matches(it)}
    fun request(symbol:String):Request? {
        val collection=id(symbol) ?: return null
        val url="https://api-mainnet.magiceden.dev/v2/collections/".toHttpUrl().newBuilder()
            .addPathSegment(collection).addPathSegment("stats").build()
        return Request.Builder().url(url).get().build()
    }
    fun parse(data:JSONObject,symbol:String,retrievedAt:Long):JSONObject? = try {
        val collection=requireNotNull(id(symbol))
        require(data.getString("symbol")==collection && retrievedAt>0)
        val floor=data.get("floorPrice") as? Number ?: error("missing numeric floor")
        val lamports=floor.toDouble()
        require(lamports.isFinite() && lamports>0 && lamports<=9e15 && lamports==kotlin.math.floor(lamports))
        val metrics=JSONObject().put("floor_price_lamports",lamports.toLong())
            .put("floor_price_native",lamports/1e9)
        val listed=(data.opt("listedCount") as? Number)?.toDouble()
        if(listed!=null && listed.isFinite() && listed>=0 && listed<=1e9 && listed==kotlin.math.floor(listed))
            metrics.put("listed_count",listed.toLong())
        JSONObject().put("market","NFT").put("symbol",collection).put("currency","SOL")
            .put("chain","solana").put("source_route","magiceden_public_collection_snapshot")
            .put("retrieved_at",Instant.ofEpochMilli(retrievedAt).toString())
            .put("provider_observation_timestamp_known",false).put("live_feed_verified",false)
            .put("status","collection_snapshot_freshness_unverified").put("orders_enabled",false).put("metrics",metrics)
    } catch(_:Exception){null}
}
