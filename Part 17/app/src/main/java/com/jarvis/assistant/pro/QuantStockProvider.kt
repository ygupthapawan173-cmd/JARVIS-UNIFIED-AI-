package com.jarvis.assistant.pro

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Optional licensed daily market data; never an intraday feed or trading account. */
internal object QuantStockProvider {
    private val zone=ZoneId.of("Asia/Kolkata")
    private fun prefs(c:Context)=EncryptedSharedPreferences.create(c.applicationContext,
        "quant_stock_data_config",MasterKey.Builder(c.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    private fun validKey(key:String)=key.length in 8..256 && key.all{it.code in 33..126}
    fun save(c:Context,key:String):Boolean {
        if(!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID) || !validKey(key))return false
        return runCatching{prefs(c).edit().putString("data_key",key).commit()}.getOrDefault(false)
    }
    fun clear(c:Context){runCatching{prefs(c).edit().clear().commit()}}
    private fun mic(market:String)=when(market){"NSE"->"XNSE";"BSE"->"XBOM";else->null}
    private fun isIndex(market:String,symbol:String)=market=="NSE" && symbol in setOf("NIFTY50","BANKNIFTY")
    fun request(c:Context,market:String,symbol:String):Request? {
        if(!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID) || !QuantJournal.validSymbol(symbol))return null
        val exchange=mic(market) ?: return null
        val key=runCatching{prefs(c).getString("data_key",null)}.getOrNull() ?: return null
        if(!validKey(key))return null
        val url="https://api.twelvedata.com/time_series".toHttpUrl().newBuilder()
            .addQueryParameter("symbol",symbol).addQueryParameter("mic_code",exchange)
            .addQueryParameter("interval","1day").addQueryParameter("outputsize","300")
            .addQueryParameter("order","asc").addQueryParameter("format","JSON").build()
        return Request.Builder().url(url).header("Authorization","apikey "+key).get().build()
    }
    internal fun parse(data:JSONObject,market:String,symbol:String,now:Long,
        scorer:((DoubleArray,DoubleArray,Double)->Double?)?=null):JSONObject? = try {
        val expectedMic=requireNotNull(mic(market))
        require(QuantJournal.validSymbol(symbol) && now>0 && data.optString("status")=="ok")
        val meta=data.getJSONObject("meta")
        require(meta.getString("symbol").uppercase(Locale.ROOT)==symbol &&
            meta.getString("mic_code")==expectedMic && meta.getString("currency")=="INR" &&
            meta.getString("interval")=="1day")
        val index=isIndex(market,symbol)
        val type=meta.getString("type").lowercase(Locale.ROOT)
        require(if(index) type=="index" else type in setOf("common stock","stock","equity","preferred stock"))
        val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val values=data.getJSONArray("values")
        require(values.length() in 60..300)
        val bars=mutableListOf<QuantSignalResearch.Bar>()
        var previous:LocalDate?=null
        var lastDate:LocalDate?=null
        for(i in 0 until values.length()){
            val row=values.getJSONObject(i)
            val date=LocalDate.parse(row.getString("datetime"))
            require(!date.isAfter(today) && (previous==null || date.isAfter(previous)))
            previous=date
            // Exclude today's session even if the provider returns a partial bar.
            if(date==today)continue
            val o=row.getDouble("open");val h=row.getDouble("high")
            val l=row.getDouble("low");val c=row.getDouble("close")
            val volume=if(index) 0.0 else row.getDouble("volume")
            bars.add(QuantSignalResearch.Bar(date.atStartOfDay(zone).toInstant().toEpochMilli(),o,h,l,c,volume))
            lastDate=date
        }
        QuantSignalResearch.validate(bars)
        val last=requireNotNull(lastDate)
        val closes=bars.map{it.close}
        JSONObject().put("market",market).put("symbol",symbol).put("currency","INR")
            .put("instrument_type",if(index)"index" else "stock")
            .put("source_route","twelvedata_licensed_daily_history")
            .put("status","historical_daily_research_only")
            .put("session_date",last.toString()).put("session_timezone","Asia/Kolkata")
            .put("retrieved_at",Instant.ofEpochMilli(now).toString())
            .put("observation_time_precision","session_date_only")
            .put("calendar_days_since_session",java.time.temporal.ChronoUnit.DAYS.between(last,today))
            .put("live_feed_verified",false).put("orders_enabled",false)
            .put("metrics",JSONObject().put("last_close",closes.last()).put("sma20",closes.takeLast(20).average())
                .put("sma50",closes.takeLast(50).average()))
            .put("historical_scenario",QuantSignalJson.scenario(QuantSignalResearch.scenario(bars)))
            .put("scenario_evaluation",QuantScenarioEvaluation.evaluate(bars))
            .put("model_forecast",QuantSignalJson.forecast(QuantSignalResearch.forecast(closes,scorer)))
    } catch(_:Exception){null}
}
