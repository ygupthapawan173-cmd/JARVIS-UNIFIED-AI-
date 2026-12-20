package com.jarvis.assistant.ui.part12

import android.content.Context
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.pro.JvaPlugins
import com.jarvis.assistant.pro.PluginImporter
import com.jarvis.assistant.pro.QuantProAccess
import com.jarvis.assistant.pro.RetiredPlugins
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Plugin Store: lists every plugin file of a GitHub folder (default: the project's plugin-store folder) and installs it in one tap. */
class PluginStoreActivity : AppCompatActivity() {

    private class Item(val file: String, val jva: String, val id: String, val name: String, val category: String, val description: String, val note: String, val version: String)

    companion object {
        internal const val DEFAULT_SOURCE = "ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/plugin-store"
        internal const val FEATURED_FILE = "universal_tool_studio_rw.jva"
        internal const val RAW_INDEX_FILE = "index.json"
        private const val DEFAULT_RAW_BASE = "https://raw.githubusercontent.com/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/main/plugin-store/"
        internal fun rawIndexUrl(source: String): String? =
            if (source == DEFAULT_SOURCE) DEFAULT_RAW_BASE + RAW_INDEX_FILE else null

        /** Convert the first-party raw index to the same listing shape used by the REST API. */
        internal fun rawIndexListing(source: String, text: String): JSONArray {
            require(source == DEFAULT_SOURCE) { "Raw catalog is only available for the official store." }
            val index = JSONObject(text)
            require(index.optInt("schemaVersion") == 1) { "Unsupported catalog schema." }
            val files = index.getJSONArray("files")
            require(files.length() in 1..200) { "Invalid catalog size." }
            val seen = mutableSetOf<String>()
            val listing = JSONArray()
            for (i in 0 until files.length()) {
                val name = files.getString(i)
                require(Regex("^[a-zA-Z0-9_-]{1,100}\\.jva$").matches(name) && seen.add(name)) {
                    "Invalid or duplicate catalog filename."
                }
                listing.put(JSONObject().put("name", name).put("type", "file")
                    .put("download_url", DEFAULT_RAW_BASE + name))
            }
            return listing
        }
        internal fun listingUrl(source: String): String {
            val parts = source.split("/")
            require(parts.size >= 3 && parts.all { it.isNotBlank() && it != "." && it != ".." }) {
                "Source must look like owner/repo/path"
            }
            val encoded = parts.joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            val repoPath = encoded.split("/", limit = 3)
            return "https://api.github.com/repos/" + repoPath[0] + "/" + repoPath[1] +
                "/contents/" + repoPath[2] + if (source == DEFAULT_SOURCE) "?ref=main" else ""
        }
        internal fun featuredUrl(source: String, refresh: Long): String? =
            if (source == DEFAULT_SOURCE) "https://raw.githubusercontent.com/" +
                source.substringBeforeLast('/') + "/main/plugin-store/" + FEATURED_FILE + "?refresh=" + refresh else null
    }

    private data class StoreLoad(val entries: List<Item>, val message: String)
    private var loadJob: kotlinx.coroutines.Job? = null
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private lateinit var col: LinearLayout
    private lateinit var status: TextView
    private val items = ArrayList<Item>()

    private fun prefs() = getSharedPreferences("jarvis_plugin_store", Context.MODE_PRIVATE)
    private fun source(): String {
        val own = DEFAULT_SOURCE
        val saved = prefs().getString("source", own).orEmpty()
        // Migrate only the original default; preserve explicitly configured custom sources.
        return if (saved.isBlank() || saved.equals("tajim879/JARVIS-Voice-Assistant/plugin-store", ignoreCase = true)) own else saved
    }

    private lateinit var scroll: ScrollView
    private lateinit var search: EditText
    private val tabs = mutableListOf<TextView>()
    private var tab = 0
    private var category = ""
    private var loading = false
    private val cyan = Color.rgb(65, 225, 255)
    private val ink = Color.rgb(5, 15, 35)
    private val muted = Color.rgb(176, 197, 226)
    private fun dp(n: Int) = UiKit.dp(this, n)
    private fun gradient(a: Int, b: Int = a, r: Int = 18) =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(a, b)).apply {
            cornerRadius = dp(r).toFloat()
        }
    private fun stack(horizontal: Boolean = false) = LinearLayout(this).apply {
        orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (horizontal) gravity = Gravity.CENTER_VERTICAL
    }
    private fun flex() = LinearLayout.LayoutParams(0, -2, 1f)
    private fun label(value: String, size: Int = 14, tint: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(tint)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(3), 0, dp(3))
        }
    private fun action(value: String, click: () -> Unit) = label(value, 14, ink, true).apply {
        background = gradient(cyan, Color.rgb(40, 193, 255), 26)
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(15), dp(6), dp(15), dp(6))
        setOnClickListener { click() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab") ?: 0
        category = savedInstanceState?.getString("category").orEmpty()
        val root = stack()
        root.background = gradient(Color.rgb(9, 29, 65), ink, 0)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left + dp(16), bars.top, bars.right + dp(16), bars.bottom)
            insets
        }
        val header = stack(true)
        header.addView(label("‹", 32).apply {
            contentDescription = "Back"
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { finish() }
        }, dp(48), dp(54))
        header.addView(label("Plugin Store", 21, bold = true), flex())
        header.addView(label("⋮", 26).apply {
            gravity = Gravity.CENTER
            contentDescription = "Store options"
            setOnClickListener { anchor ->
                PopupMenu(this@PluginStoreActivity, anchor).apply {
                    menu.add(0, 1, 0, "Refresh")
                    menu.add(0, 2, 1, "Change source")
                    setOnMenuItemClickListener {
                        if (it.itemId == 1) load() else changeSource()
                        true
                    }
                    show()
                }
            }
        }, dp(48), dp(54))
        root.addView(header)
        search = UiKit.input(this, "Search plugins", savedInstanceState?.getString("query").orEmpty()).apply {
            background = gradient(Color.rgb(20, 45, 82), r = 28)
            setTextColor(Color.WHITE)
            setHintTextColor(muted)
            setPadding(dp(18), dp(10), dp(14), dp(10))
            minHeight = dp(48)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            doAfterTextChanged { render(true) }
        }
        root.addView(search)
        val nav = stack(true)
        listOf("Explore", "Categories", "Installed").forEachIndexed { i, title ->
            val button = label(title, 14).apply {
                gravity = Gravity.CENTER
                minHeight = dp(52)
                setOnClickListener {
                    tab = i
                    category = ""
                    render(true)
                }
            }
            tabs.add(button)
            nav.addView(button, flex())
        }
        root.addView(nav)
        scroll = ScrollView(this)
        col = stack().apply { setPadding(0, dp(8), 0, dp(28)) }
        scroll.addView(col)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        status = label("", 13, muted)
        refreshLocal()
        load()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", tab)
        outState.putString("category", category)
        outState.putString("query", search.text.toString())
        super.onSaveInstanceState(outState)
    }

    private fun load() {
        loadJob?.cancel()
        val selectedSource = source()
        items.clear()
        loading = true
        status.text = "Loading plugins…"
        render()
        loadJob = lifecycleScope.launch {
            // Show the newly published plugin independently of the folder index.
            val featured = withContext(Dispatchers.IO) {
                featuredUrl(selectedSource, System.currentTimeMillis())?.let { url ->
                    try { parseItem(FEATURED_FILE, get(url)) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { null }
                }
            }
            if (featured != null) {
                items.add(featured)
                status.text = "Featured plugin loaded. Fetching remaining store items…"
                render()
            }
            val result = withContext(Dispatchers.IO) { fetchAll(selectedSource, featured) }
            items.clear()
            items.addAll(result.entries)
            loading = false
            status.text = if (result.message == "Loaded " + items.size + " plugin(s).") "" else result.message
            render()
        }
    }

    private fun changeSource() {
        val input = UiKit.input(this, "owner/repo/path", source())
        AlertDialog.Builder(this).setTitle("Plugin store source").setView(input)
            .setPositiveButton("Save") { _, _ -> prefs().edit().putString("source", input.text.toString().trim().trim('/')).apply(); load() }
            .setNeutralButton("Reset") { _, _ -> prefs().edit().remove("source").apply(); load() }
            .setNegativeButton("Cancel", null).show()
    }

    private suspend fun get(url: String): String {
        val uri = java.net.URI(url)
        require(uri.scheme == "https" && uri.userInfo == null &&
            uri.host in setOf("api.github.com", "raw.githubusercontent.com") &&
            (uri.port == -1 || uri.port == 443)) { "Unsupported GitHub download URL." }
        val request = Request.Builder().url(url)
            .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
            .header("User-Agent", "JARVIS-PluginStore")
            .header("Accept", "application/vnd.github+json").build()
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        return http.newCall(request).readStoreText()
    }

    private fun parseItem(name: String, text: String): Item {
        val conv = PluginImporter.convert(name, text)
        val jva = conv.jva ?: error(conv.message)
        val o = JSONObject(jva)
        require(o.optInt("jva") >= 1 && Regex("[a-z0-9_-]{2,40}").matches(o.optString("id")) &&
            o.optString("name").isNotBlank()) { "Invalid plugin metadata." }
        return Item(name, jva, o.getString("id"), o.getString("name"), o.optString("category", "tools"),
            o.optString("description"), conv.message, o.optString("version"))
    }

    private suspend fun fetchAll(selectedSource: String, featured: Item?): StoreLoad {
        val found = linkedMapOf<String, Item>()
        if (featured != null) found[featured.id] = featured
        var listingNote = ""
        val arr = try {
            JSONArray(get(listingUrl(selectedSource)))
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) {
            val primaryError = (e.message ?: "Network unavailable").take(120)
            val rawUrl = rawIndexUrl(selectedSource)
                ?: return StoreLoad(found.values.toList(), "Loaded " + found.size +
                    " plugin(s). Store index: " + primaryError + ". Use Refresh to retry.")
            try {
                val raw = get(rawUrl)
                rawIndexListing(selectedSource, raw).also {
                    prefs().edit().putString("official_raw_catalog", raw).apply()
                    listingNote = " Raw catalog fallback active."
                }
            } catch (rawError: kotlinx.coroutines.CancellationException) { throw rawError }
            catch (rawError: Exception) {
                val cached = prefs().getString("official_raw_catalog", null)
                try {
                    require(!cached.isNullOrBlank()) { "No saved catalog." }
                    rawIndexListing(selectedSource, cached).also {
                        listingNote = " Saved catalog fallback; refresh when online."
                    }
                } catch (cacheError: Exception) {
                    return StoreLoad(found.values.toList(), "Loaded " + found.size +
                        " plugin(s). Store index: " + primaryError + "; raw catalog: " +
                        (rawError.message ?: "Unavailable").take(120) + ". Use Refresh to retry.")
                }
            }
        }
        var failed = 0
        var firstError = ""
        var skipped = 0
        for (i in 0 until arr.length()) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val f = arr.optJSONObject(i) ?: continue
            val name = f.optString("name")
            if (f.optString("type") != "file" || name.startsWith("README", true) || name == RAW_INDEX_FILE) continue
            if (f.optLong("size") > 1_500_000) { skipped++; continue }
            if (featured != null && name == featured.file) continue
            try {
                val url = f.optString("download_url")
                val item = parseItem(name, get(url))
                if (item.id !in found) found[item.id] = item
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                failed++
                if (firstError.isBlank()) firstError = name + ": " + (e.message ?: "Download failed").take(120)
            }
        }
        return StoreLoad(found.values.toList(),
            "Loaded " + found.size + " plugin(s)." + listingNote +
                (if (failed > 0) " " + failed + " failed (" + firstError + "). Refresh to retry." else "") +
                (if (skipped > 0) " " + skipped + " oversized file(s) skipped." else ""))
    }

    private var local = emptyMap<String, Item>()
    private var missing = emptySet<String>()

    private fun refreshLocal() {
        val registered = com.jarvis.assistant.pro.PluginManager.list(this).map { it.name }.toSet()
        val list = JvaPlugins.list(this)
        missing = list.filter { p -> p.toolNames.any { it !in registered } }.map { it.id }.toSet()
        local = list.filter { eligible(it.id, it.category) }.associate { p ->
            p.id to Item("", "", p.id, p.name, p.category, p.description, "", p.version)
        }
    }

    private fun eligible(id: String, category: String) =
        !RetiredPlugins.isStoreRetired(id, category) && QuantProAccess.allowsPlugin(this, id)

    private fun newer(p: Item) = local[p.id]?.let {
        com.jarvis.assistant.pro.PluginReleasePolicy.newer(p.version, it.version)
    } == true

    private fun heading(title: String) {
        col.addView(label(title, 19, bold = true).apply {
            setPadding(0, dp(18), 0, dp(10))
        })
    }

    private fun icon(p: Item, size: Int): TextView {
        val (symbol, color) = when {
            "ayurveda" in p.id -> "🌿" to 0x137B5D
            "quant" in p.id -> "📈" to 0x00768D
            "planner" in p.id -> "📅" to 0xA65D15
            "study" in p.id -> "📚" to 0x5441B6
            "voice" in p.id -> "🎙" to 0x155EBF
            "studio" in p.id || "coder" in p.id -> "</>" to 0x5142C1
            "knowledge" in p.id -> "🌐" to 0x12609F
            else -> p.name.take(1).uppercase() to 0x2865B1
        }
        return label(symbol, size / 3, bold = true).apply {
            gravity = Gravity.CENTER
            background = gradient(color or Color.BLACK, Color.rgb(18, 35, 78), size / 4)
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    private fun featured(p: Item) {
        val panel = stack(true).apply {
            background = gradient(Color.rgb(66, 49, 157), Color.rgb(0, 99, 150), 22)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            setOnClickListener { details(p) }
        }
        val copy = stack()
        copy.addView(label("Featured", 13, cyan, true))
        copy.addView(label(p.name, 20, bold = true).apply { maxLines = 3 })
        copy.addView(action("View") { details(p) }, -2, -2)
        panel.addView(copy, flex())
        panel.addView(icon(p, 76))
        col.addView(panel)
    }

    private fun recommendations(entries: List<Item>) {
        heading("Recommended")
        val strip = stack(true)
        for (p in entries) {
            val tile = stack()
            tile.gravity = Gravity.CENTER_HORIZONTAL
            tile.setOnClickListener { details(p) }
            tile.addView(icon(p, 64))
            tile.addView(label(p.name.removePrefix("JARVIS "), 13).apply {
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, -1, dp(52))
            strip.addView(tile, dp(106), -2)
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        })
    }

    private fun row(p: Item, toggle: Boolean = false) {
        val line = stack(true)
        line.setPadding(0, dp(12), 0, dp(12))
        line.setOnClickListener { details(p) }
        line.addView(icon(p, 50))
        val copy = stack()
        copy.setPadding(dp(12), 0, dp(8), 0)
        copy.addView(label(p.name, 15, bold = true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val summary = if (p.id in missing) "Repair tools" else if (newer(p)) "Version " + p.version
            else p.description.ifBlank { p.category }
        if (!toggle || p.id in missing) copy.addView(label(summary, 13, muted).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        line.addView(copy, flex())
        when {
            toggle -> line.addView(UiKit.pluginSwitch(this, p.id, p.name) { render() }.apply {
                text = ""
                minWidth = dp(48)
            })
            p.id !in local || newer(p) -> line.addView(action(if (newer(p)) "Update" else "Install") {
                review(listOf(p))
            })
            else -> line.addView(label("Installed", 13, cyan))
        }
        col.addView(line)
        col.addView(View(this).apply { setBackgroundColor(0x263AAFEA) }, -1, dp(1))
    }

    private fun render(reset: Boolean = false) {
        if (reset) scroll.scrollTo(0, 0)
        col.removeAllViews()
        tabs.forEachIndexed { i, button ->
            button.isSelected = i == tab
            button.setTextColor(if (i == tab) cyan else muted)
            button.typeface = if (i == tab) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            button.setBackgroundColor(if (i == tab) 0x222FE1FF else Color.TRANSPARENT)
        }
        val query = search.text.toString().trim()
        fun match(p: Item) = StoreSearch.matches(query, p.name, p.id, p.description, p.category)
        val catalog = items.filter { eligible(it.id, it.category) }
        val visible = catalog.filter { match(it) }
        if (loading) col.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }, -1, dp(6))
        if (status.text.isNotBlank() && !loading) {
            col.addView(status)
            col.addView(action("Refresh") { load() }, -2, -2)
        }
        when (tab) {
            2 -> {
                val installed = local.values.filter { match(it) }
                val updates = catalog.filter { newer(it) && local[it.id]?.let { old -> match(old) } == true }
                if (updates.isNotEmpty()) {
                    heading("Updates available")
                    if (updates.size > 1) col.addView(action(if (query.isBlank()) "Update all" else "Update results") {
                        review(updates)
                    }, -2, -2)
                    updates.forEach { row(it) }
                }
                heading("My plugins")
                if (installed.isEmpty()) col.addView(label(if (query.isEmpty()) "No plugins installed yet." else "No matches", 15, muted))
                installed.forEach { row(it, true) }
            }
            1 -> {
                if (category.isEmpty()) {
                    for ((name, group) in visible.groupBy { it.category.ifBlank { "Other" } }.toSortedMap()) {
                        col.addView(label(name.replaceFirstChar { it.uppercase() } + "  ·  " + group.size + "   ›", 17).apply {
                            minHeight = dp(60)
                            gravity = Gravity.CENTER_VERTICAL
                            setOnClickListener { category = name; render(true) }
                        })
                    }
                    if (visible.isEmpty() && !loading) col.addView(label("No matching categories"))
                } else {
                    col.addView(action("‹ All categories") { category = ""; render(true) }, -2, -2)
                    heading(category)
                    val group = visible.filter { it.category.ifBlank { "Other" } == category }
                    if (group.isEmpty() && !loading) col.addView(label("No matches"))
                    group.forEach { row(it) }
                }
            }
            else -> {
                if (query.isEmpty() && visible.isNotEmpty()) {
                    featured(visible.first())
                    val picks = visible.drop(1).filter { it.id !in local }.sortedBy { it.name }.take(5)
                    if (picks.isNotEmpty()) recommendations(picks)
                    val rest = visible.drop(1).filterNot { it in picks }
                    if (rest.isNotEmpty()) heading("More plugins")
                    rest.forEach { row(it) }
                } else {
                    if (visible.isEmpty() && !loading) col.addView(label("No matching plugins"))
                    visible.forEach { row(it) }
                }
            }
        }
    }
    private fun details(p: Item) {
        val content = stack().apply { setPadding(dp(20), dp(20), dp(20), dp(20)) }
        val dialog = AlertDialog.Builder(this).setView(ScrollView(this).apply {
            setBackgroundColor(ink)
            addView(content)
        }).create()
        content.addView(icon(p, 72))
        content.addView(label(p.name, 21, bold = true))
        content.addView(label(listOf(p.category, p.version).filter { it.isNotBlank() }.joinToString(" · "), 14, cyan))
        val installed = local[p.id]
        val raw = if (p.jva.isNotEmpty()) p.jva else runCatching { JvaPlugins.rawText(this, p.id) }.getOrNull().orEmpty()
        if (p.jva.isNotEmpty() && (installed == null || newer(p))) {
            content.addView(action(if (installed == null) "Install" else "Update") {
                dialog.dismiss()
                review(listOf(p))
            })
        }
        content.addView(label("About this plugin", 17, bold = true))
        content.addView(label(p.description.ifBlank { "No description provided." }, 15, muted))
        if (raw.isNotBlank()) {
            val tools = runCatching { JSONObject(raw).optJSONArray("tools") }.getOrNull()
            if (tools != null && tools.length() > 0) {
                content.addView(label("Voice tools", 17, bold = true))
                val names = (0 until tools.length()).mapNotNull { i ->
                    tools.optJSONObject(i)?.optString("name")?.replace('_', ' ')
                }
                content.addView(label(names.joinToString(" · "), 14, muted))
            }
            content.addView(label("Permissions", 17, bold = true))
            content.addView(label(permissions(raw), 14, muted))
        }
        if (installed != null) {
            content.addView(label("Installed " + installed.version, 15, cyan))
            content.addView(UiKit.pluginSwitch(this, p.id, p.name) { dialog.dismiss(); render() }.apply {
                setTextColor(Color.WHITE)
            })
            if (p.id in missing) content.addView(UiKit.repairToolsButton(this, p.id, p.name) {
                dialog.dismiss()
                refreshLocal()
                render()
            })
            content.addView(label("Uninstall", 15, Color.rgb(255, 148, 160)).apply {
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setOnClickListener {
                    AlertDialog.Builder(this@PluginStoreActivity).setTitle("Uninstall " + installed.name + "?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Uninstall") { _, _ ->
                            dialog.dismiss()
                            if (!JvaPlugins.remove(this@PluginStoreActivity, p.id)) {
                                Toast.makeText(this@PluginStoreActivity, "Could not uninstall plugin", Toast.LENGTH_LONG).show()
                            }
                            refreshLocal()
                            render()
                        }.show()
                }
            })
        }
        content.addView(label("Close", 15, cyan).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setOnClickListener { dialog.dismiss() }
        })
        dialog.show()
    }

    private fun permissions(raw: String) =
        JvaPlugins.permissionsOf(raw).joinToString("\n").ifBlank { "No permissions listed" }

    private fun review(entries: List<Item>) {
        val verb = if (entries.size > 1) "Update all" else if (newer(entries.first())) "Update" else "Install"
        val message = entries.joinToString("\n\n") { p ->
            p.name + " " + p.version + "\n" + permissions(p.jva)
        }
        AlertDialog.Builder(this).setTitle(verb + "?")
            .setMessage(message + "\n\nSource: " + source() + "\nOnly install plugins you trust.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton(verb) { _, _ ->
                val failures = mutableListOf<String>()
                for (p in entries) {
                    val err = JvaPlugins.install(this, p.jva)
                    if (err == null) {
                        com.jarvis.assistant.ai.ActivityLog.add(this, "Plugin installed: " + p.name)
                    } else failures.add(p.name + ": " + err)
                }
                refreshLocal()
                render()
                if (failures.isEmpty()) Toast.makeText(this, "Installed: " + entries.size, Toast.LENGTH_SHORT).show()
                else AlertDialog.Builder(this).setTitle("Could not install")
                    .setMessage(failures.joinToString("\n")).setPositiveButton("OK", null).show()
            }.show()
    }
}
