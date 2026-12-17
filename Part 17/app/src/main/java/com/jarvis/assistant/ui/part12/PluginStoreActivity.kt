package com.jarvis.assistant.ui.part12

import android.content.Context
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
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
    private var filter = "all"

    private fun prefs() = getSharedPreferences("jarvis_plugin_store", Context.MODE_PRIVATE)
    private fun source(): String {
        val own = DEFAULT_SOURCE
        val saved = prefs().getString("source", own).orEmpty()
        // Migrate only the original default; preserve explicitly configured custom sources.
        return if (saved.isBlank() || saved.equals("tajim879/JARVIS-Voice-Assistant/plugin-store", ignoreCase = true)) own else saved
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        col = UiKit.page(this, "Plugin Store")
        status = UiKit.label(this, "", 12f, muted = true)
        load()
    }

    private fun load() {
        loadJob?.cancel()
        val selectedSource = source()
        filter = "all"
        items.clear()
        col.removeAllViews()
        col.addView(UiKit.label(this, "Source: " + selectedSource + "  (GitHub folder: owner/repo/path)", 11f, muted = true))
        val bar = LinearLayout(this)
        bar.addView(UiKit.chip(this, "Refresh", false) { load() })
        bar.addView(UiKit.chip(this, "Change source", false) { changeSource() })
        col.addView(bar)
        col.addView(status)
        status.text = "Loading the store ..."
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
            status.text = result.message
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

    private fun get(url: String): String {
        val uri = java.net.URI(url)
        require(uri.scheme == "https" && uri.userInfo == null &&
            uri.host in setOf("api.github.com", "raw.githubusercontent.com") &&
            (uri.port == -1 || uri.port == 443)) { "Unsupported GitHub download URL." }
        val request = Request.Builder().url(url)
            .cacheControl(okhttp3.CacheControl.FORCE_NETWORK)
            .header("User-Agent", "JARVIS-PluginStore")
            .header("Accept", "application/vnd.github+json").build()
        return http.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "GitHub HTTP " + response.code }
            val body = response.body ?: error("Empty GitHub response.")
            check(!body.source().request(2_000_001L)) { "GitHub response too large." }
            body.string()
        }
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

    private fun render() {
        // keep the top rows (source, buttons, status): remove only previous cards
        for (i in col.childCount - 1 downTo 0) if (col.getChildAt(i).tag == "item" || col.getChildAt(i).tag == "filter") col.removeViewAt(i)
        val installed = JvaPlugins.list(this).associateBy { it.id }
        val registeredTools = com.jarvis.assistant.pro.PluginManager.list(this).map { it.name }.toSet()
        val bar = LinearLayout(this)
        for (c in listOf("all", "coding", "tools", "apps", "skills")) bar.addView(UiKit.chip(this, c, filter == c) { filter = c; render() })
        val filters = android.widget.HorizontalScrollView(this).apply {
            tag = "filter"
            isHorizontalScrollBarEnabled = false
            addView(bar)
        }
        col.addView(filters)
        for (it in items.filter { (filter == "all" || it.category == filter) && !RetiredPlugins.isStoreRetired(it.id, it.category) && QuantProAccess.allowsPlugin(this, it.id) }) {
            val card = UiKit.card(this); card.tag = "item"
            card.addView(UiKit.label(this, it.name + "  \u00B7  " + it.category, 16f, bold = true))
            if (it.version.isNotBlank()) card.addView(UiKit.label(this, "Version " + it.version, 11f, muted = true))
            if (it.description.isNotBlank()) card.addView(UiKit.label(this, it.description, 12f, muted = true))
            val has = it.id in installed
            val newer = has && it.version.isNotBlank() && installed[it.id]?.version != it.version
            val row = LinearLayout(this)
            val missing = installed[it.id]?.toolNames?.any { name -> name !in registeredTools } == true
            val label = when {
                newer -> "Update to v" + it.version
                missing -> "Repair tools"
                else -> "Install"
            }
            if (!has || newer || missing) row.addView(UiKit.chip(this, label, true) {
                val perms = JvaPlugins.permissionsOf(it.jva)
                androidx.appcompat.app.AlertDialog.Builder(this).setTitle(it.name + " will:")
                    .setMessage("- " + perms.joinToString("\n- ") + "\n\nOnly install plugins you trust.")
                    .setPositiveButton("Install") { _, _ ->
                        val err = JvaPlugins.install(this, it.jva)
                        if (err == null) com.jarvis.assistant.ai.ActivityLog.add(this, "Plugin installed: " + it.name)
                        android.widget.Toast.makeText(this, err ?: (it.name + " installed"), android.widget.Toast.LENGTH_SHORT).show()
                        render()
                    }.setNegativeButton("Cancel", null).show()
            })
            if (row.childCount > 0) card.addView(row)
            if (has) card.addView(UiKit.pluginSwitch(this, it.id, it.name) { render() })
            col.addView(card)
        }
    }
}
