package com.jarvis.assistant.pro

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import org.json.JSONObject

/** Shared foreground/background rotation and persisted threshold deduplication. */
object QuantMonitor {
    private val lock = Mutex()
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("quant_monitor",Context.MODE_PRIVATE)
    data class Result(val attempted: Int, val updated: Int, val alerts: List<String>)
    suspend fun cycle(context: Context, limit: Int): Result = lock.withLock {
        if (!QuantProAccess.allowsPlugin(context,QuantProAccess.PLUGIN_ID)) return@withLock Result(0,0,emptyList())
        val p = prefs(context)
        val rows = QuantJournal.snapshot(context)
        val configured = QuantBackendClient.config(context) != null
        val activeKeys = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.mapNotNull { row ->
            row.optJSONObject("levels")?.let { "state:" + row.optString("key") + ":" + it.optLong("createdAt") }
        }.toSet()
        val cleanup = p.edit()
        for (key in p.all.keys) if (key.startsWith("state:") && key !in activeKeys) cleanup.remove(key)
        cleanup.apply()
        val all = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
            .filter { it.optString("market") == "CRYPTO" || (it.optString("market") in setOf("NSE","BSE") && configured) }
            .sortedBy { it.optString("key") }
        if (all.isEmpty()) return@withLock Result(0,0,emptyList())
        val count = minOf(limit.coerceIn(1,10),all.size)
        val cursor = p.getInt("cursor",0).coerceAtLeast(0) % all.size
        var updated = 0
        var attempted = 0
        val alerts = mutableListOf<String>()
        for (i in 0 until count) {
            coroutineContext.ensureActive()
            if (!QuantProAccess.allowsPlugin(context,QuantProAccess.PLUGIN_ID)) break
            val row = all[(cursor+i)%all.size]
            attempted++
            if (!QuantBackendClient.quote(context,row.optString("market"),row.optString("symbol"))) continue
            updated++
            val next = QuantJournal.snapshot(context)
            val fresh = (0 until next.length()).mapNotNull { next.optJSONObject(it) }.firstOrNull { it.optString("key") == row.optString("key") } ?: continue
            val level = fresh.optJSONObject("levels") ?: continue
            val at = fresh.optLong("quoteAt")
            if (fresh.optBoolean("delayed",true) || !QuantPaperMath.fresh(at,level.optLong("createdAt"),System.currentTimeMillis())) continue
            val state = QuantLevelState.status(level.optString("direction"),level.optDouble("entry"),level.optDouble("target"),level.optDouble("stop"),fresh.optDouble("price"),at,System.currentTimeMillis())
            val key = "state:" + fresh.optString("key") + ":" + level.optLong("createdAt")
            val before = p.getString(key,null)
            if (before != state) {
                p.edit().putString(key,state).apply()
                if (before != null && QuantPaperMath.thresholdState(state)) alerts.add(fresh.optString("symbol") + " · " + state)
            }
        }
        p.edit().putInt("cursor",(cursor+attempted)%all.size).apply()
        Result(attempted,updated,alerts)
    }
}
