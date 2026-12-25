package com.jarvis.assistant.pro
import android.content.Context
import org.json.JSONObject
import java.time.Instant

internal object QuantLocalMarketStore {
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences("quant_authorized_local_v1",Context.MODE_PRIVATE)
    @Synchronized
    fun importCsv(c:Context,text:String):JSONObject? {
        if(!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID)) return null
        return try {
            val d=QuantLocalMarketData.parse(text,System.currentTimeMillis())
            val report=JSONObject().put("market",d.market).put("symbol",d.symbol).put("currency",d.currency)
                .put("source_route","user_supplied_csv_unverified").put("status","historical_research_only")
                .put("live_feed_verified",false).put("orders_enabled",false)
                .put("source_label_user_supplied",d.source)
                .put("observation_time_precision",if(d.sessionDatesOnly) "session_date_only" else "user_supplied_timestamp")
            if(d.market=="NFT"){
                val m=QuantLocalMarketData.nftMetrics(d)
                report.put("as_of",Instant.ofEpochMilli(m.observedAt).toString())
                    .put("metrics",JSONObject().put("collection_floor",m.floor).put("last_period_volume",m.volume)
                        .put("last_period_sales",m.sales).put("floor_change_over_up_to_seven_observations",m.floorChange))
            } else {
                val bars=d.bars; val closes=bars.map{it.close}
                if(d.sessionDatesOnly) report.put("session_date",Instant.ofEpochMilli(bars.last().at)
                    .atZone(java.time.ZoneId.of("Asia/Kolkata")).toLocalDate().toString())
                    .put("session_timezone","Asia/Kolkata").put("as_of_is_ordering_marker",true)
                val sma20 = closes.takeLast(20).average()
                val sma50 = closes.takeLast(50).average()
                report.put("as_of",Instant.ofEpochMilli(bars.last().at).toString())
                    .put("instrument_type",if(QuantLocalMarketData.isIndex(d)) "index" else "stock")
                    .put("metrics",JSONObject().put("last_close",closes.last()).put("sma20",sma20)
                        .put("sma50",sma50).put("regime",classifyRegime(closes)))
                    .put("historical_scenario",QuantSignalJson.scenario(QuantSignalResearch.scenario(bars)))
                    .put("scenario_evaluation",QuantScenarioEvaluation.evaluate(bars))
                    .put("model_forecast",QuantSignalJson.forecast(QuantSignalResearch.forecast(closes,QuantOnnxScorer::score)))
            }
            val key=d.market+":"+d.symbol
            val p=prefs(c)
            val prior=p.getString("report:$key",null)?.let{JSONObject(it)}
            if(prior!=null && Instant.parse(prior.getString("as_of"))>Instant.parse(report.getString("as_of"))) return null
            val others=p.all.keys.filter{it.startsWith("time:") && it!="time:$key"}.sortedByDescending{p.getLong(it,0)}
            val edit=p.edit().putString("report:$key",report.toString()).putLong("time:$key",System.currentTimeMillis())
            for(k in others.drop(15)) edit.remove(k).remove("report:"+k.removePrefix("time:"))
            if(edit.commit()) report else null
        } catch (_:Exception){null}
    }
    @Synchronized
    fun read(c:Context,market:String,symbol:String):JSONObject? {
        if(!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID) || market !in setOf("NSE","BSE","NFT") || !QuantJournal.validSymbol(symbol)) return null
        return try {
            val raw=prefs(c).getString("report:$market:$symbol",null) ?: return null
            val r=JSONObject(raw)
            if(r.optString("market")==market && r.optString("symbol")==symbol && r.opt("orders_enabled")==false &&
                Instant.parse(r.getString("as_of")).toEpochMilli() in 1..System.currentTimeMillis()) r else null
        } catch (_:Exception){null}
    }

    private fun classifyRegime(closes: List<Double>): String {
        if (closes.size < 25) return "INSUFFICIENT_DATA"
        val fast = closes.takeLast(10).average()
        val slow = closes.takeLast(25).average()
        val trend = if (slow > 0.0) (fast / slow - 1.0) else 0.0
        val rets = closes.takeLast(21).zipWithNext().mapNotNull { (a, b) -> if (a > 0.0) (b / a - 1.0) else null }
        val mean = if (rets.isNotEmpty()) rets.average() else 0.0
        val sd = if (rets.size >= 2) kotlin.math.sqrt(rets.sumOf { (it - mean) * (it - mean) } / (rets.size - 1)) else 0.0
        return when {
            sd >= 0.03 -> "HIGH_VOLATILITY"
            trend >= 0.015 -> "TRENDING_UP"
            trend <= -0.015 -> "TRENDING_DOWN"
            else -> "SIDEWAYS"
        }
    }
}
