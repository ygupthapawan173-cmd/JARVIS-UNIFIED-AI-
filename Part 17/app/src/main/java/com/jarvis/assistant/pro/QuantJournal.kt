package com.jarvis.assistant.pro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Local, bounded market research journal. Never stores orders or account credentials. */
object QuantJournal {
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("quant_local_journal", Context.MODE_PRIVATE)
    private fun symbol(value: String): String = value.trim().uppercase(Locale.ROOT)
    internal fun validSymbol(value: String): Boolean = Regex("[A-Z0-9._&-]{1,24}").matches(value)
    private fun positive(value: Double): Boolean = value.isFinite() && value > 0.0

    @Synchronized
    fun snapshot(context: Context): JSONArray =
        try { JSONArray(prefs(context).getString("records", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }

    private fun upsert(context: Context, key: String, changes: JSONObject) {
        val old = snapshot(context)
        val row = (0 until old.length()).mapNotNull { old.optJSONObject(it) }.firstOrNull { it.optString("key") == key }
            ?: JSONObject().put("key", key)
        for (k in changes.keys()) row.put(k, changes.get(k))
        row.put("updatedAt", System.currentTimeMillis())
        val out = JSONArray().put(row)
        for (i in 0 until old.length()) {
            val previous = old.optJSONObject(i) ?: continue
            if (previous.optString("key") != key && out.length() < 40) out.put(previous)
        }
        prefs(context).edit().putString("records", out.toString()).apply()
    }

    /** Accept only timestamped source snapshots, never model-supplied numbers. */
    @Synchronized
    fun acceptQuote(context: Context, market: String, asset: String, price: Double, timestamp: Long,
                    source: String, currency: String, change: Double, delayed: Boolean): Boolean {
        if (!QuantProAccess.allowsPlugin(context,QuantProAccess.PLUGIN_ID) || market !in setOf("NSE","BSE","CRYPTO") ||
            !validSymbol(asset) || !positive(price) || timestamp <= 0L || timestamp > System.currentTimeMillis() ||
            source.isBlank() || (market != "CRYPTO" && currency != "INR")) return false
        val old = snapshot(context)
        val key = "$market:$asset"
        val previous = (0 until old.length()).mapNotNull { old.optJSONObject(it) }.firstOrNull { it.optString("key") == key }
        if (timestamp <= (previous?.optLong("quoteAt") ?: 0L)) return false
        val row = JSONObject().put("market",market).put("symbol",asset).put("price",price).put("quoteAt",timestamp)
            .put("source",source.take(120)).put("currency",currency.take(12)).put("delayed",delayed)
            .put("change",if(change.isFinite()) change else JSONObject.NULL)
        upsert(context,key,row)
        return true
    }

    /** Called only for successful first-party GET responses, never model-invented quotes. */
    @Synchronized
    fun capture(context: Context, name: String, url: String, args: JSONObject, body: String) {
        if (!QuantProAccess.allowsTool(context, name)) return
        val uri = java.net.URI(url)
        if (uri.scheme != "https" || uri.host != "data-api.binance.vision") return
        val pair = symbol(args.optString("symbol"))
        if (!validSymbol(pair)) return
        val row = JSONObject().put("market", "CRYPTO").put("symbol", pair)
        when (name) {
            "qox_crypto_24h" -> {
                if (uri.path != "/api/v3/ticker/24hr") return
                val data = JSONObject(body)
                if (data.optString("symbol") != pair || !positive(data.optDouble("lastPrice"))) return
                acceptQuote(context,"CRYPTO",pair,data.optDouble("lastPrice"),data.optLong("closeTime"),
                    "Binance public spot 24h","",data.optDouble("priceChangePercent"),false)
                return
            }
            "qox_crypto_candles" -> {
                if (uri.path != "/api/v3/klines") return
                val interval = args.optString("interval")
                if (interval !in setOf("15m", "1h", "1d")) return
                val array = JSONArray(body)
                val points = JSONArray()
                val now = System.currentTimeMillis()
                for (i in 0 until minOf(array.length(), 12)) {
                    val a = array.optJSONArray(i) ?: continue
                    val o = a.optDouble(1); val high = a.optDouble(2); val low = a.optDouble(3); val close = a.optDouble(4)
                    val at = a.optLong(6)
                    if (at in 1..now && listOf(o, high, low, close).all(::positive) && high >= maxOf(o, close) && low <= minOf(o, close)) {
                        points.put(JSONArray().put(o).put(high).put(low).put(close).put(at))
                    }
                }
                if (points.length() == 0) return
                row.put("candles", points).put("interval", interval).put("candlesAt", points.getJSONArray(points.length()-1).getLong(4))
            }
            else -> return
        }
        upsert(context, "CRYPTO:" + pair, row)
    }

    @Synchronized
    fun recordResearch(context: Context, market: String, asset: String, note: String): Boolean {
        if (!QuantProAccess.allowsPlugin(context, QuantProAccess.PLUGIN_ID)) return false
        val m = market.trim().uppercase(Locale.ROOT)
        val a = symbol(asset)
        if (m !in setOf("NSE", "BSE", "CRYPTO") || !validSymbol(a) || note.isBlank()) return false
        val now = System.currentTimeMillis()
        val rows = snapshot(context)
        val old = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.firstOrNull { it.optString("key") == "$m:$a" }
        val previous = old?.optJSONArray("history") ?: JSONArray()
        val history = JSONArray().put(JSONObject().put("at", now).put("note", note.trim().take(900)))
        for (i in 0 until minOf(previous.length(), 9)) history.put(previous.getJSONObject(i))
        upsert(context, "$m:$a", JSONObject().put("market", m).put("symbol", a)
            .put("note", note.trim().take(900)).put("noteAt", now).put("history", history))
        return true
    }
    /** User requests explicit tracking of hypothetical levels, not trade execution. */
    @Synchronized
    fun trackLevels(context: Context, market: String, asset: String, direction: String,
                    entry: Double, target: Double, stop: Double): Boolean {
        if (!QuantProAccess.allowsPlugin(context, QuantProAccess.PLUGIN_ID)) return false
        val m = market.trim().uppercase(Locale.ROOT)
        val a = symbol(asset)
        val side = direction.trim().uppercase(Locale.ROOT)
        if (m !in setOf("NSE", "BSE", "CRYPTO") || !validSymbol(a) || !QuantLevelState.valid(side, entry, target, stop)) return false
        upsert(context, "$m:$a", JSONObject().put("market", m).put("symbol", a)
            .put("levels", JSONObject().put("direction", side).put("entry", entry).put("target", target)
                .put("stop", stop).put("createdAt", System.currentTimeMillis())))
        return true
    }

    /** Explicit local file import: display as unverified historical research, not live engine status. */
    @Synchronized
    fun importReport(context: Context, text: String): Boolean = storeReport(context, text, false)

    @Synchronized
    internal fun acceptNativeReport(context: Context, report: JSONObject, cached: Boolean = false): Boolean =
        storeReport(context, report.toString(), true, cached)

    private fun historyPrefs(c: Context) = c.applicationContext.getSharedPreferences("quant_native_history_v1", Context.MODE_PRIVATE)

    @Synchronized
    internal fun cacheHistory(c: Context, asset: String, raw: String, capturedAt: Long) {
        if (!QuantProAccess.allowsPlugin(c, QuantProAccess.PLUGIN_ID) ||
            !Regex("[A-Z0-9]{1,24}").matches(asset) || raw.length > 256_000 ||
            capturedAt <= 0 || capturedAt > System.currentTimeMillis()) return
        val p = historyPrefs(c)
        val existing = p.all.keys.filter { it.startsWith("at:") && it != "at:$asset" }
            .sortedByDescending { p.getLong(it,0L) }
        val edit = p.edit().putLong("at:$asset",capturedAt).putString("raw:$asset",raw)
        for (key in existing.drop(7)) {
            edit.remove(key).remove("raw:" + key.removePrefix("at:"))
        }
        edit.apply()
    }

    @Synchronized
    internal fun cachedHistory(c: Context, asset: String): Pair<String,Long>? {
        if (!QuantProAccess.allowsPlugin(c, QuantProAccess.PLUGIN_ID) ||
            !Regex("[A-Z0-9]{1,24}").matches(asset)) return null
        val p = historyPrefs(c)
        val at = p.getLong("at:$asset",0L)
        val now = System.currentTimeMillis()
        if (at <= 0 || at > now || now-at > 7*86_400_000L) return null
        val raw = p.getString("raw:$asset",null) ?: return null
        return if (raw.length <= 256_000) raw to at else null
    }

    private fun storeReport(context: Context, text: String, native: Boolean, cached: Boolean = false): Boolean {
        if (!QuantProAccess.allowsPlugin(context, QuantProAccess.PLUGIN_ID) || text.length > 64_000) return false
        return try {
            val report = JSONObject(text)
            val m = report.getString("market")
            val a = symbol(report.getString("symbol"))
            if (report.optInt("schema") != 1 || report.optString("status") != "historical_research" ||
                !report.has("orders_enabled") || report.optBoolean("orders_enabled", true) ||
                m !in setOf("NSE", "BSE", "CRYPTO") || !validSymbol(a)) return false
            val metrics = report.getJSONObject("metrics")
            val at = java.time.Instant.parse(metrics.getString("as_of")).toEpochMilli()
            if (at <= 0 || at > System.currentTimeMillis()) return false
            val sanitized = JSONObject().put("asOf", at).put("native", native).put("cached", native && cached)
            for (key in listOf("last_close", "sma20", "sma50", "rsi14_simple", "return_volatility20_per_bar")) {
                val v = metrics.optDouble(key)
                if (v.isFinite()) sanitized.put(key, v)
            }
            val replay = report.optJSONObject("paper_benchmark")
            if (replay != null) for (key in listOf("paper_return", "buy_hold_net", "max_drawdown_mark_to_market", "trade_events", "evaluation_bars")) {
                val v = replay.optDouble(key)
                if (v.isFinite()) sanitized.put(key, v)
            }
            if (native) {
                for (key in listOf("historical_scenario","model_forecast","scenario_evaluation")) {
                    report.optJSONObject(key)?.let { sanitized.put(key,it) }
                }
            }
            if (native) report.optJSONObject("forecast_benchmark")?.let { forecast ->
                if (forecast.optString("status") == "retrospective_baseline_not_ai") {
                    val clean = JSONObject()
                    for (key in listOf("samples","mae","persistence_mae","direction_accuracy")) {
                        val v = forecast.optDouble(key)
                        if (v.isFinite()) clean.put(key,v)
                    }
                    sanitized.put("forecastBenchmark",clean)
                }
            }
            val evidence = JSONArray()
            val items = report.optJSONArray("evidence") ?: JSONArray()
            val engines = setOf("qlib","rd-agent","chronos","tradingagents","nautilustrader","finrl","cryptofeed","openalgo")
            for (i in 0 until minOf(items.length(), 8)) {
                val item = items.optJSONObject(i) ?: continue
                val engine = item.optString("engine")
                if (engine in engines) evidence.put(JSONObject().put("engine",engine)
                    .put("status","imported_unverified")
                    .put("summary",item.optString("summary").take(500))
                    .put("source",item.optString("source").take(250))
                    .put("as_of",item.optString("as_of").take(40)))
            }
            sanitized.put("evidence",evidence)
            upsert(context, "$m:$a", JSONObject().put("market",m).put("symbol",a).put("offlineReport",sanitized))
            true
        } catch (_: Exception) { false }
    }
}
