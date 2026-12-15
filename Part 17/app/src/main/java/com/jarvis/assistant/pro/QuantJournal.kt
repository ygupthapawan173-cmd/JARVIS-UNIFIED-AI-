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
                val timestamp = data.optLong("closeTime")
                if (timestamp <= 0L || timestamp > System.currentTimeMillis() + 60_000L) return
                row.put("price", data.getDouble("lastPrice")).put("quoteAt", timestamp)
                val change = data.optDouble("priceChangePercent")
                if (change.isFinite()) row.put("change", change)
                row.put("source", "Binance public spot 24h")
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
        upsert(context, "$m:$a", JSONObject().put("market", m).put("symbol", a)
            .put("note", note.trim().take(900)).put("noteAt", System.currentTimeMillis()))
        return true
    }
}
