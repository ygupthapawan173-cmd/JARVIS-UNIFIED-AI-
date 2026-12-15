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
import com.jarvis.assistant.pro.QuantPaperMath
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.jarvis.assistant.pro.QuantBackendClient
import com.jarvis.assistant.pro.QuantMonitor
import com.jarvis.assistant.pro.QuantAlertJob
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
    private var refreshJob: Job? = null
    private var monitorJob: Job? = null
    private var healthJob: Job? = null
    private var analysisJob: Job? = null
    private var streamJob: Job? = null
    private lateinit var streamStatus: TextView
    private lateinit var streamControl: TextView
    private val localMarketPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && QuantProAccess.allowsPlugin(this,QuantProAccess.PLUGIN_ID)) lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        val bytes = java.io.ByteArrayOutputStream(); val buf = ByteArray(4096)
                        while (true) {
                            val n = stream.read(buf); if (n < 0) break
                            if (bytes.size()+n > 256000) error("Dataset too large")
                            bytes.write(buf,0,n)
                        }
                        com.jarvis.assistant.pro.QuantLocalMarketStore.importCsv(this@QuantTerminalActivity,bytes.toString("UTF-8"))
                    }
                }.getOrNull()
            }
            if (!isFinishing && !isDestroyed) androidx.appcompat.app.AlertDialog.Builder(this@QuantTerminalActivity)
                .setTitle("Local historical research · not live")
                .setMessage(report?.toString(2) ?: "Invalid or unavailable dataset")
                .setPositiveButton("Close",null).show()
        }
    }
    private var providerResearchState = "No stock / NFT research requested"
    private var backendState = "Backend not checked"
    private var engineStatus = emptyList<String>()
    private var lastCycle = "No refresh attempted"
    private lateinit var backgroundControl: TextView
    private lateinit var monitorControl: TextView
    private var alertSummary = "No new observed threshold changes."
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

    private suspend fun cycle(notify: Boolean) {
        val result = QuantMonitor.cycle(this,10)
        lastCycle = "Updated snapshots: ${result.updated}/${result.attempted} · " + date(System.currentTimeMillis())
        if (notify) android.widget.Toast.makeText(this,"Updated snapshots: ${result.updated}/${result.attempted}",android.widget.Toast.LENGTH_SHORT).show()
        if (result.alerts.isNotEmpty()) {
            alertSummary = result.alerts.take(3).joinToString("\n")
            android.widget.Toast.makeText(this,alertSummary,android.widget.Toast.LENGTH_LONG).show()
        }
        if (!isFinishing) render()
    }
    private fun refreshQuotes() {
        if (refreshJob?.isActive == true || monitorJob?.isActive == true) return
        refreshJob = lifecycleScope.launch { cycle(true) }
    }
    private fun toggleMonitor() {
        if (monitorJob?.isActive == true) { stopMonitor(); render(); return }
        if (!QuantProAccess.allowsPlugin(this,QuantProAccess.PLUGIN_ID)) return
        refreshJob?.cancel()
        monitorControl.text = "Stop monitor"
        monitorJob = lifecycleScope.launch {
            while (isActive && QuantProAccess.allowsPlugin(this@QuantTerminalActivity,QuantProAccess.PLUGIN_ID)) {
                cycle(false)
                delay(60_000L)
            }
        }
        render()
    }
    private fun stopMonitor() {
        monitorJob?.cancel(); monitorJob = null
        refreshJob?.cancel(); refreshJob = null
        if (::monitorControl.isInitialized) monitorControl.text = "Start monitor"
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) toggleBackground()
    }
    private fun toggleBackground() {
        val next = !QuantAlertJob.enabled(this)
        if (next && android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val ok = QuantAlertJob.setEnabled(this,next)
        backgroundControl.text = if(QuantAlertJob.enabled(this)) "Disable background alerts" else "Enable background alerts"
        android.widget.Toast.makeText(this,if(ok) (if(next) "Background snapshots enabled (OS scheduled, 15+ min)" else "Background alerts disabled") else "Notifications unavailable or scheduling failed",android.widget.Toast.LENGTH_SHORT).show()
        render()
    }
    private fun analyzeCrypto() {
        if (analysisJob?.isActive == true || !QuantProAccess.allowsPlugin(this,QuantProAccess.PLUGIN_ID)) return
        val field = android.widget.EditText(this).apply { hint = "BTCUSDT"; setSingleLine(true) }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Analyze crypto history (1h)")
            .setView(field).setNegativeButton("Cancel",null)
            .setPositiveButton("Analyze") { _,_ ->
                val symbol = field.text.toString().trim().uppercase(Locale.ROOT)
                if (!Regex("[A-Z0-9]{1,24}").matches(symbol)) {
                    android.widget.Toast.makeText(this,"Enter a valid public spot pair",android.widget.Toast.LENGTH_SHORT).show()
                } else if (analysisJob?.isActive != true) {
                    analysisJob = lifecycleScope.launch {
                        val result = QuantBackendClient.analyzeEvidence(this@QuantTerminalActivity,"CRYPTO",symbol)
                        val message = when(result?.optString("source_route")) {
                            "native_binance_1h" -> "On-device historical analysis saved"
                            "cached_native_binance_1h" -> "Cached historical analysis saved; not live"
                            "optional_backend_unverified" -> "Optional historical backend report saved; unverified"
                            else -> "No valid historical data available"
                        }
                        android.widget.Toast.makeText(this@QuantTerminalActivity,message,android.widget.Toast.LENGTH_SHORT).show()
                        if (!isFinishing) render()
                    }
                }
            }.show()
    }
    private fun stopStream() {
        streamJob?.cancel(); streamJob=null
        if (::streamControl.isInitialized) streamControl.text="Start public crypto stream"
        if (::streamStatus.isInitialized) streamStatus.text="Stream off · no live quote"
    }
    private fun toggleStream() {
        if (streamJob?.isActive==true) { stopStream(); return }
        if (!QuantProAccess.allowsPlugin(this,QuantProAccess.PLUGIN_ID)) return
        val field=android.widget.EditText(this).apply { hint="BTCUSDT"; setSingleLine(true) }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Public spot trade stream")
            .setView(field).setNegativeButton("Cancel",null)
            .setPositiveButton("Start"){_,_ ->
                val symbol=field.text.toString().trim().uppercase(Locale.ROOT)
                if (!Regex("[A-Z0-9]{1,24}").matches(symbol)) {
                    android.widget.Toast.makeText(this,"Invalid pair",android.widget.Toast.LENGTH_SHORT).show()
                } else if(streamJob?.isActive!=true) {
                    streamControl.text="Stop public crypto stream"
                    streamJob=lifecycleScope.launch {
                        com.jarvis.assistant.pro.QuantPublicStream.watch(this@QuantTerminalActivity,symbol,
                            { state -> streamStatus.text=state },
                            { tick -> streamStatus.text=symbol+" · "+String.format(Locale.US,"%.6f",tick.price)+" · "+date(tick.at)+" · sampled public trade" })
                    }
                }
            }.show()
    }
    private fun analyzeOtherMarket() {
        if (analysisJob?.isActive == true || !QuantProAccess.allowsPlugin(this,QuantProAccess.PLUGIN_ID)) return
        val markets=arrayOf("NSE","BSE","NFT")
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Select research market")
            .setItems(markets){_,index ->
                val market=markets[index]
                val field=android.widget.EditText(this).apply {
                    hint=if(market=="NFT") "CoinGecko collection ID" else if(market=="NSE") "SBIN / NIFTY50 / BANKNIFTY" else "BSE ticker"
                    setSingleLine(true)
                }
                androidx.appcompat.app.AlertDialog.Builder(this).setTitle("$market research")
                    .setView(field).setNegativeButton("Cancel",null)
                    .setPositiveButton("Analyze"){_,_ ->
                        val symbol=com.jarvis.assistant.pro.QuantProviderStatus.normalize(market,field.text.toString())
                        val valid=if(market=="NFT") com.jarvis.assistant.pro.QuantNftProvider.collectionId(symbol)!=null ||
                            QuantJournal.validSymbol(symbol) else QuantJournal.validSymbol(symbol)
                        if(!valid) {
                            android.widget.Toast.makeText(this,"Invalid research identifier",android.widget.Toast.LENGTH_SHORT).show()
                        } else if(analysisJob?.isActive!=true && QuantProAccess.allowsPlugin(this,QuantProAccess.PLUGIN_ID)) {
                            providerResearchState="$market $symbol · requesting research"
                            render()
                            analysisJob=lifecycleScope.launch {
                                val result=QuantBackendClient.analyzeEvidence(this@QuantTerminalActivity,market,symbol)
                                if(!QuantProAccess.allowsPlugin(this@QuantTerminalActivity,QuantProAccess.PLUGIN_ID)) return@launch
                                val route=result?.optString("source_route").orEmpty()
                                providerResearchState=when(route) {
                                    "twelvedata_licensed_daily_history" -> "$market $symbol · provider daily data received; not live"
                                    "coingecko_demo_collection_snapshot" -> "NFT $symbol · collection snapshot received; freshness unverified"
                                    "user_supplied_csv_unverified" -> "$market $symbol · imported historical fallback; provider not verified"
                                    "optional_backend_unverified" -> "$market $symbol · optional backend evidence; direct provider not verified"
                                    else -> "$market $symbol · no valid data · "+(result?.optString("provider_status")?.takeIf{it.isNotBlank()} ?: "check key, entitlement, symbol and network")
                                }
                                if(!isFinishing && !isDestroyed) {
                                    render()
                                    androidx.appcompat.app.AlertDialog.Builder(this@QuantTerminalActivity)
                                        .setTitle("Market research · source and limitations")
                                        .setMessage(result?.toString(2) ?: providerResearchState)
                                        .setPositiveButton("Close",null).show()
                                }
                            }
                        }
                    }.show()
            }.setNegativeButton("Cancel",null).show()
    }
    private fun configureStockData() {
        val field=android.widget.EditText(this).apply {
            hint="Personal licensed Twelve Data API key"
            inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Stock data (optional)")
            .setMessage("End-of-day data only. Your plan must authorize the requested exchange and symbol. No broker access.")
            .setView(field).setNegativeButton("Cancel",null)
            .setNeutralButton("Clear"){_,_->com.jarvis.assistant.pro.QuantStockProvider.clear(this)}
            .setPositiveButton("Save"){_,_->
                val ok=com.jarvis.assistant.pro.QuantStockProvider.save(this,field.text.toString().trim())
                android.widget.Toast.makeText(this,if(ok)"Data key saved; connectivity not yet verified" else "Invalid data key",android.widget.Toast.LENGTH_SHORT).show()
            }.show()
    }
    private fun configureNftData() {
        val field=android.widget.EditText(this).apply {
            hint="Personal CoinGecko demo API key"
            inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("NFT data (optional)")
            .setMessage("Personal read-only data key. Stored locally; no wallet or trading access.")
            .setView(field).setNegativeButton("Cancel",null)
            .setNeutralButton("Clear"){_,_->com.jarvis.assistant.pro.QuantNftProvider.clear(this)}
            .setPositiveButton("Save"){_,_->
                val ok=com.jarvis.assistant.pro.QuantNftProvider.save(this,field.text.toString().trim())
                android.widget.Toast.makeText(this,if(ok)"Data key saved; connectivity not yet verified" else "Invalid data key",android.widget.Toast.LENGTH_SHORT).show()
            }.show()
    }
    private fun checkBackend() {
        healthJob?.cancel()
        healthJob = lifecycleScope.launch {
            val health = QuantBackendClient.health(this@QuantTerminalActivity)
            val engines = health?.optJSONObject("engines")
            val present = engines?.let { e -> e.keys().asSequence().count { e.optJSONObject(it)?.optBoolean("package_present") == true } } ?: 0
            backendState = if(health == null) "Optional backend unavailable / not configured · native crypto supported" else "Backend reachable · $present/8 packages reported installed · runtime not verified"
            engineStatus = listOf("qlib","rd-agent","chronos","tradingagents","nautilustrader","finrl","cryptofeed","openalgo").map { name ->
                val item = engines?.optJSONObject(name)
                name + " · " + when { health == null -> "not checked"; item?.optBoolean("package_present") == true -> "package present / runtime unverified"; else -> "not reported installed" }
            }
            if (!isFinishing) render()
        }
    }
    private fun configureBackend() {
        val fields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18),dp(8),dp(18),dp(8)) }
        val address = android.widget.EditText(this).apply { hint = "https://your-server.example"; setSingleLine(true); setText(QuantBackendClient.config(this@QuantTerminalActivity)?.url?.toString().orEmpty()) }
        val token = android.widget.EditText(this).apply { hint = "Private report service token (not broker key)"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD; setSingleLine(true) }
        fields.addView(address); fields.addView(token)
        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Read-only research backend").setView(fields)
            .setPositiveButton("Save") { _,_ ->
                val ok = QuantBackendClient.save(this,address.text.toString(),token.text.toString())
                android.widget.Toast.makeText(this,if(ok) "Backend saved; checking" else "Invalid HTTPS origin or token",android.widget.Toast.LENGTH_SHORT).show()
                if(ok) checkBackend()
            }.setNeutralButton("Disconnect") { _,_ -> QuantBackendClient.clear(this); checkBackend() }
            .setNegativeButton("Cancel",null).show()
    }
    override fun onStop() {
        stopMonitor()
        healthJob?.cancel()
        if(analysisJob?.isActive==true && providerResearchState.endsWith(" · requesting research")) providerResearchState="Research cancelled · terminal closed"
        analysisJob?.cancel()
        stopStream()
        super.onStop()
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
        root.addView(label("Stock daily data settings",14f,cyan).apply { setOnClickListener { configureStockData() } })
        root.addView(label("NFT data settings",14f,cyan).apply { setOnClickListener { configureNftData() } })
        streamControl=label("Start public crypto stream",14f,cyan,true).apply { setOnClickListener { toggleStream() } }
        streamStatus=label("Stream off · no live quote",11f,muted)
        root.addView(streamControl); root.addView(streamStatus)
        root.addView(label("Analyze crypto history",14f,cyan,true).apply { setOnClickListener { analyzeCrypto() } })
        root.addView(label("Analyze stock / index / NFT",14f,cyan,true).apply { setOnClickListener { analyzeOtherMarket() } })
        root.addView(label("Import authorized stock / index / NFT CSV",14f,cyan).apply { setOnClickListener { localMarketPicker.launch(arrayOf("text/csv","text/plain","application/octet-stream")) } })
        monitorControl = label("Start monitor", 14f, cyan, true).apply { setOnClickListener { toggleMonitor() } }
        root.addView(monitorControl)
        backgroundControl = label(if(QuantAlertJob.enabled(this)) "Disable background alerts" else "Enable background alerts",14f,cyan,true).apply { setOnClickListener { toggleBackground() } }
        root.addView(backgroundControl)
        root.addView(label("Backend settings / health",14f,cyan).apply { setOnClickListener { configureBackend() } })
        val scroll = ScrollView(this).apply { isFillViewport = true }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(14), 0, dp(16)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }
    override fun onResume() {
        super.onResume()
        if (!QuantProAccess.allowsPlugin(this, QuantProAccess.PLUGIN_ID)) { finish(); return }
        if (::body.isInitialized) { render(); checkBackend() }
    }
    private fun render() {
        if (!QuantProAccess.allowsPlugin(this, QuantProAccess.PLUGIN_ID)) { finish(); return }
        body.removeAllViews()
        val rows = QuantJournal.snapshot(this)
        body.addView(section().apply {
            addView(label("MARKET RADAR", 12f, cyan, true))
            addView(label("${rows.length()}  tracked assets", 25f, white, true))
            addView(label("Public data snapshots • Local research journal", 12f, muted))
            addView(label(backendState,12f,muted))
            addView(label(providerResearchState,12f,muted))
            addView(label("Advanced engine runtime verification pending",12f,muted))
            addView(label(if(QuantAlertJob.enabled(this@QuantTerminalActivity)) "Background snapshots enabled · OS scheduled, 15+ min" else "Background alerts off",11f,muted))
            addView(label("Manual trading only · No broker access", 12f, cyan))
            addView(label(if (monitorJob?.isActive == true) "MONITOR ON · 60s between cycles, 10 rotating assets" else "MONITOR OFF · Opt in on this screen",11f,muted))
            addView(label(lastCycle,11f,muted))
            addView(label(alertSummary,11f,cyan))
            for (status in engineStatus) addView(label(status,11f,muted))
            addView(RadarView(), LinearLayout.LayoutParams(-1,dp(120)))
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
                    addView(label("Snapshot: " + date(at) + " · " + row.optString("source") + " " + row.optString("currency"), 11f, muted))
                    if (row.optBoolean("delayed",true)) addView(label("DELAYED / UNKNOWN LIVE STATUS",11f,cyan))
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
                    val observed = if (!row.optBoolean("delayed",true) && quoteAt >= levels.optLong("createdAt"))
                        QuantLevelState.status(levels.optString("direction"),e,t,stop,row.optDouble("price"),quoteAt,System.currentTimeMillis())
                        else "AWAITING NEW QUOTE"
                    addView(label(observed + " · Snapshot only, no fills", 11f, muted))
                    if (!row.optBoolean("delayed",true) && QuantPaperMath.fresh(quoteAt,levels.optLong("createdAt"),System.currentTimeMillis())) {
                        QuantPaperMath.percent(levels.optString("direction"),e,row.optDouble("price"))?.let { value ->
                            addView(label(String.format(Locale.US,"Reference P/L %+.2f%% · hypothetical, before costs",value),13f,if(value>=0) green else red))
                        }
                    }
                }
                row.optJSONObject("offlineReport")?.let { report ->
                    addView(label(when {
                        report.optBoolean("cached") -> "CACHED ON-DEVICE RESEARCH · NOT LIVE"
                        report.optBoolean("native") -> "ON-DEVICE HISTORICAL RESEARCH · BINANCE 1H"
                        else -> "IMPORTED HISTORICAL RESEARCH · UNVERIFIED"
                    }, 11f, cyan, true))
                    addView(label("As of " + date(report.optLong("asOf")),11f,muted))
                    for (k in listOf("sma20","sma50","rsi14_simple","paper_return","buy_hold_net","max_drawdown_mark_to_market")) {
                        if (report.has(k)) addView(label(k + ": " + String.format(Locale.US,"%.4f",report.optDouble(k)),12f,white))
                    }
                    report.optJSONObject("historical_scenario")?.let { scenario ->
                        addView(label("HISTORICAL SCENARIO · NOT LIVE SIGNAL",11f,cyan,true))
                        addView(label(scenario.optString("status"),11f,muted))
                        if (scenario.optString("status") == "historical_scenario_unvalidated") {
                            addView(label(scenario.optString("direction") + " · hypothetical reference levels",12f,white))
                            for (key in listOf("entry_low","entry_high","stop","support","resistance"))
                                addView(label(key + ": " + String.format(Locale.US,"%.6f",scenario.optDouble(key)),12f,white))
                            addView(label("Historical targets: " + scenario.optJSONArray("targets").toString(),12f,white))
                        }
                    }
                    report.optJSONObject("scenario_evaluation")?.let { evaluation ->
                        addView(label("HISTORICAL TOUCH EVALUATION · NO VERIFIED FILLS",11f,cyan,true))
                        addView(label("Six-bar windows: " + evaluation.optInt("windows"),12f,white))
                        val counts=evaluation.optJSONObject("counts")
                        if(counts!=null) for(key in listOf("no_setup","entry_not_observed","ambiguous","stop_observed","target_observed","unresolved"))
                            addView(label(key + ": " + counts.optInt(key),12f,white))
                        if(!evaluation.isNull("target_fraction_among_resolved"))
                            addView(label(String.format(Locale.US,"Target touches among resolved: %.1f%%",100*evaluation.optDouble("target_fraction_among_resolved")),12f,muted))
                    }
                    report.optJSONObject("model_forecast")?.let { forecast ->
                        addView(label("RIDGE AR(3) · HISTORICAL MODEL, NOT CALIBRATED",11f,cyan,true))
                        addView(label("Inference: " + forecast.optString("inference_backend","kotlin_ridge"),11f,muted))
                        for (key in listOf("next_bar_estimate","empirical_residual_low","empirical_residual_high","mae","persistence_mae"))
                            addView(label(key + ": " + String.format(Locale.US,"%.6f",forecast.optDouble(key)),12f,white))
                        forecast.optJSONObject("quality_gate")?.let { gate ->
                            addView(label(if(gate.optString("status")=="model_research_only") "MODEL RESEARCH ONLY · NOT VALIDATED"
                                else "NO VALIDATED MODEL EDGE · PERSISTENCE BASELINE",11f,cyan,true))
                            addView(label("Selected reference estimate: " + String.format(Locale.US,"%.6f",gate.optDouble("selected_estimate")),12f,white))
                            if(!gate.isNull("relative_skill")) addView(label(String.format(Locale.US,"Historical relative skill: %+.2f%%",100*gate.optDouble("relative_skill")),12f,muted))
                        }
                    }
                    report.optJSONObject("forecastBenchmark")?.let { benchmark ->
                        addView(label("HISTORICAL FORECAST BASELINE · NOT AI OR LIVE ACCURACY",11f,cyan,true))
                        addView(label("Samples: " + benchmark.optInt("samples"),11f,muted))
                        for (k in listOf("mae","persistence_mae")) {
                            if (benchmark.has(k)) addView(label(k + ": " + String.format(Locale.US,"%.4f",benchmark.optDouble(k)),12f,white))
                        }
                        if (benchmark.has("direction_accuracy"))
                            addView(label(String.format(Locale.US,"Historical direction: %.1f%%",100*benchmark.optDouble("direction_accuracy")),12f,white))
                    }
                    val ev = report.optJSONArray("evidence") ?: JSONArray()
                    for (i in 0 until ev.length()) {
                        val item = ev.optJSONObject(i) ?: continue
                        addView(label(item.optString("engine") + " · imported / unverified",11f,muted))
                        val summary = item.optString("summary")
                        if (summary.isNotBlank()) addView(label(summary,12f,white))
                        val source = item.optString("source")
                        if (source.isNotBlank()) addView(label(source + " · " + item.optString("as_of"),11f,muted))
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
    private inner class RadarView : View(this@QuantTerminalActivity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val cx = width/2f; val cy = height/2f
            val radius = minOf(cx,cy)*.82f
            paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1).toFloat()
            paint.color = Color.rgb(41,63,80)
            for (i in 1..3) canvas.drawCircle(cx,cy,radius*i/3,paint)
            for (i in 0..7) {
                val angle = i*Math.PI/4
                val x = cx+radius*kotlin.math.cos(angle).toFloat()
                val y = cy+radius*kotlin.math.sin(angle).toFloat()
                canvas.drawLine(cx,cy,x,y,paint)
                paint.style = Paint.Style.FILL
                paint.color = muted
                canvas.drawCircle(x,y,dp(3).toFloat(),paint)
                paint.style = Paint.Style.STROKE
                paint.color = Color.rgb(41,63,80)
            }
            paint.style = Paint.Style.FILL; paint.color = cyan
            paint.textAlign = Paint.Align.CENTER; paint.textSize = dp(13).toFloat()
            canvas.drawText("QOX",cx,cy+dp(4),paint)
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
