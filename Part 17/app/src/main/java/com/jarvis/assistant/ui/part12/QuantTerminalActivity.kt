package com.jarvis.assistant.ui.part12

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.pro.QuantJournal
import com.jarvis.assistant.pro.QuantProAccess
import com.jarvis.assistant.pro.QuantLevelState
import com.jarvis.assistant.pro.PluginManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.result.contract.ActivityResultContracts
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** On-demand, read-only terminal. No background UI launch or polling. */
class QuantTerminalActivity : AppCompatActivity() {
    private val bg = Color.rgb(7, 11, 18)
    private val panel = Color.rgb(15, 26, 38)
    private val cyan = Color.rgb(133, 217, 230)
    private val muted = Color.rgb(144, 170, 186)
    private val white = Color.rgb(230, 242, 246)
    private val green = Color.rgb(103, 213, 172)
    private val red = Color.rgb(232, 124, 140)
    private lateinit var body: LinearLayout
    private var refreshing = false
    private val reportPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && QuantProAccess.allowsPlugin(this, QuantProAccess.PLUGIN_ID)) lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        val bytes = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(4096)
                        while (true) {
                            val n = stream.read(buf)
                            if (n < 0) break
                            if (bytes.size() + n > 64000) error("Report too large")
                            bytes.write(buf, 0, n)
                        }
                        QuantJournal.importReport(this@QuantTerminalActivity, bytes.toString("UTF-8"))
                    } ?: false
                }.getOrDefault(false)
            }
            android.widget.Toast.makeText(this@QuantTerminalActivity, if (ok) "Historical research imported" else "Invalid report", android.widget.Toast.LENGTH_SHORT).show()
            render()
        }
    }

    private fun refreshQuotes() {
        if (refreshing || !QuantProAccess.allowsPlugin(this, QuantProAccess.PLUGIN_ID)) return
        refreshing = true
        lifecycleScope.launch {
            var success = 0
            try {
                val rows = QuantJournal.snapshot(this@QuantTerminalActivity)
                val assets = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                    .filter { it.optString("market") == "CRYPTO" && Regex("[A-Z0-9]{1,24}").matches(it.optString("symbol")) }.take(5)
                for (row in assets) {
                    if (!QuantProAccess.allowsPlugin(this@QuantTerminalActivity, QuantProAccess.PLUGIN_ID)) break
                    val result = JSONObject()
                    PluginManager.execute(this@QuantTerminalActivity, "plugin_qox_crypto_24h", JSONObject().put("symbol",row.getString("symbol")),result)
                    if (result.optBoolean("success")) success++
                }
                android.widget.Toast.makeText(this@QuantTerminalActivity,"Quote requests succeeded: $success / ${assets.size}",android.widget.Toast.LENGTH_SHORT).show()
            } finally {
                refreshing = false
                if (!isFinishing) render()
            }
        }
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density + .5f).toInt()
    private fun label(s: String, size: Float, color: Int = white, bold: Boolean = false) =
        TextView(this).apply {
            text = s; textSize = size; setTextColor(color)
            setPadding(0, dp(3), 0, dp(3))
            if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        }
    private fun surface(c: Int, radius: Int = 18) = GradientDrawable().apply {
        setColor(c); cornerRadius = dp(radius).toFloat(); setStroke(dp(1), Color.rgb(36, 57, 72))
    }
    private fun section() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = surface(panel)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
    }
    private fun date(at: Long): String = if (at > 0L) DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(at)) else "Unknown time"
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (!QuantProAccess.allowsPlugin(this, QuantProAccess.PLUGIN_ID)) { finish(); return }
        window.statusBarColor = bg; window.navigationBarColor = bg
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(bg)
            setPadding(dp(18), dp(16), dp(18), dp(12))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(label("‹  Close", 15f, cyan).apply { setOnClickListener { finish() } })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(label("Reload", 14f, cyan).apply { setOnClickListener { render() } })
        root.addView(top)
        root.addView(label("S O V E R E I G N", 23f, cyan, true))
        root.addView(label("QUANT OMEGA X   /   RESEARCH TERMINAL", 11f, muted))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(label("Refresh quotes", 13f, cyan).apply { setOnClickListener { refreshQuotes() } }, LinearLayout.LayoutParams(0, -2, 1f))
        controls.addView(label("Import report", 13f, cyan).apply { setOnClickListener { reportPicker.launch(arrayOf("application/json", "text/plain")) } }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(controls)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(14), 0, dp(16)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }
    override fun onResume() {
        super.onResume()
        if (!QuantProAccess.allowsPlugin(this, QuantProAccess.PLUGIN_ID)) { finish(); return }
        if (::body.isInitialized) render()
    }
    private fun render() {
        if (!QuantProAccess.allowsPlugin(this, QuantProAccess.PLUGIN_ID)) { finish(); return }
        body.removeAllViews()
        val rows = QuantJournal.snapshot(this)
        body.addView(section().apply {
            addView(label("MARKET RADAR", 12f, cyan, true))
            addView(label("${rows.length()}  tracked assets", 25f, white, true))
            addView(label("Public data snapshots • Local research journal", 12f, muted))
            addView(label("Advanced engines: 0 / 8 connected", 12f, muted))
            addView(label("Manual trading only · No broker access", 12f, cyan))
        })
        if (rows.length() == 0) body.addView(section().apply {
            addView(label("Awaiting research", 18f, white, true))
            addView(label("Ask JARVIS Pro for a stock or crypto analysis. Verified crypto quote snapshots and research notes will appear here. No sample prices are displayed.", 14f, muted))
        })
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            body.addView(section().apply {
                addView(label(row.optString("market") + "   /   " + row.optString("symbol"), 15f, cyan, true))
                if (row.has("price")) {
                    val price = row.optDouble("price")
                    addView(label(String.format(Locale.US, "%,.6f", price).trimEnd('0').trimEnd('.'), 28f, white, true))
                    val change = row.optDouble("change")
                    if (change.isFinite()) addView(label(String.format(Locale.US, "%+.2f%%  /  24h", change), 14f, if (change >= 0) green else red))
                    val at = row.optLong("quoteAt")
                    addView(label("Snapshot: " + date(at) + " · " + row.optString("source"), 11f, muted))
                    addView(label(if (System.currentTimeMillis()-at > 120_000L) "STALE SNAPSHOT · Refresh via voice" else "Recent snapshot · Not a streaming quote", 11f, cyan))
                } else addView(label("No verified quote stored", 13f, muted))
                val candles = row.optJSONArray("candles")
                if (candles != null && candles.length() > 0) {
                    addView(label(row.optString("interval") + " closed candles · " + date(row.optLong("candlesAt")), 11f, muted))
                    addView(CandleView(candles), LinearLayout.LayoutParams(-1, dp(160)))
                }
                row.optJSONObject("levels")?.let { levels ->
                    val e = levels.optDouble("entry"); val t = levels.optDouble("target"); val stop = levels.optDouble("stop")
                    addView(label("HYPOTHETICAL LEVEL TRACKER", 11f, cyan, true))
                    addView(label("${levels.optString("direction")}   E: $e   T: $t   SL: $stop", 13f, white))
                    val quoteAt = row.optLong("quoteAt")
                    val observed = if (quoteAt >= levels.optLong("createdAt"))
                        QuantLevelState.status(levels.optString("direction"),e,t,stop,row.optDouble("price"),quoteAt,System.currentTimeMillis())
                        else "AWAITING NEW QUOTE"
                    addView(label(observed + " · Snapshot only, no fills", 11f, muted))
                }
                row.optJSONObject("offlineReport")?.let { report ->
                    addView(label("IMPORTED HISTORICAL RESEARCH · UNVERIFIED", 11f, cyan, true))
                    addView(label("As of " + date(report.optLong("asOf")),11f,muted))
                    for (k in listOf("sma20","sma50","rsi14_simple","paper_return","buy_hold_net","max_drawdown_mark_to_market")) {
                        if (report.has(k)) addView(label(k + ": " + String.format(Locale.US,"%.4f",report.optDouble(k)),12f,white))
                    }
                    val ev = report.optJSONArray("evidence") ?: JSONArray()
                    for (i in 0 until ev.length()) {
                        val item = ev.optJSONObject(i) ?: continue
                        addView(label(item.optString("engine") + " · imported report",11f,muted))
                    }
                }
                if (row.optString("note").isNotBlank()) {
                    addView(label("AI RESEARCH NOTE · NOT VERIFIED SIGNAL", 11f, cyan, true))
                    addView(label(row.optString("note"), 14f, white))
                    addView(label(date(row.optLong("noteAt")), 11f, muted))
                    val history = row.optJSONArray("history") ?: JSONArray()
                    for (i in 1 until history.length()) {
                        val item = history.optJSONObject(i) ?: continue
                        addView(label(date(item.optLong("at")) + " · " + item.optString("note"), 12f, muted))
                    }
                }
            })
        }
    }
    private inner class CandleView(private val data: JSONArray) : View(this@QuantTerminalActivity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val rows = (0 until data.length()).mapNotNull { data.optJSONArray(it) }
            if (rows.isEmpty()) return
            val low = rows.minOf { it.optDouble(2) }
            val high = rows.maxOf { it.optDouble(1) }
            if (!low.isFinite() || !high.isFinite() || high < low) return
            val span = maxOf(high-low, maxOf(high*0.000001, 0.00000001))
            val pad = dp(8).toFloat()
            val chartH = height-2*pad
            fun y(value: Double) = pad + ((high-value)/span*chartH).toFloat()
            paint.color = Color.rgb(37, 57, 70); paint.strokeWidth = 1f
            for (i in 0..4) {
                val gy = pad + chartH*i/4
                canvas.drawLine(pad, gy, width-pad, gy, paint)
            }
            val step = (width-2*pad)/rows.size
            rows.forEachIndexed { i, a ->
                val x = pad + step*(i+.5f)
                val open = a.optDouble(0); val close = a.optDouble(3)
                paint.color = if (close >= open) green else red
                paint.strokeWidth = dp(1).toFloat()
                canvas.drawLine(x, y(a.optDouble(1)), x, y(a.optDouble(2)), paint)
                val top = minOf(y(open), y(close))
                canvas.drawRect(x-step*.27f, top, x+step*.27f, maxOf(top+dp(2), maxOf(y(open), y(close))), paint)
            }
        }
    }
}
