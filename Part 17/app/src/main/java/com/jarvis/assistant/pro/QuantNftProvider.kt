package com.jarvis.assistant.pro

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.time.Instant
import java.util.Locale

/** Personal read-only data credential, never supplied to the model. */
internal object QuantNftProvider {
    private fun prefs(c:Context)=EncryptedSharedPreferences.create(c.applicationContext,
        "quant_nft_data_config",MasterKey.Builder(c.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    private fun validKey(key:String)=key.length in 8..256 && key.all{it.code in 33..126}
    fun save(c:Context,key:String):Boolean {
        if(!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID) || !validKey(key)) return false
        return runCatching{prefs(c).edit().putString("demo_key",key).commit()}.getOrDefault(false)
    }
    fun clear(c:Context){runCatching{prefs(c).edit().clear().commit()}}
    internal fun collectionId(raw:String):String? =
        raw.lowercase(Locale.ROOT).takeIf{Regex("[a-z0-9][a-z0-9-]{0,95}").matches(it)}
    fun request(c:Context,symbol:String):Request? {
        if(!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID))return null
        val id=collectionId(symbol) ?: return null
        val key=runCatching{prefs(c).getString("demo_key",null)}.getOrNull() ?: return null
        if(!validKey(key))return null
        val url="https://api.coingecko.com/api/v3/nfts/".toHttpUrl().newBuilder()
            .addPathSegment(id).build()
        return Request.Builder().url(url).header("x-cg-demo-api-key",key).get().build()
    }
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
