package com.jarvis.assistant.pro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Part 12 plugin format: ".jva" files (JSON). One file can add
 *  - "instructions": text added to Jarvis's brain (chat + voice) while installed,
 *  - "tools": HTTPS tools (same format as the older plugin JSON, they become voice tools),
 *  - "html": a self-contained game / app that opens with Play (offline),
 *  - "python": a PC-only script (runs on the PC after Allow).
 * Only .jva files are accepted by the Plugins screen.
 */
object JvaPlugins {

    class Jva(
        val id: String, val name: String, val category: String, val description: String,
        val instructions: String, val hasHtml: Boolean, val hasPython: Boolean, val toolNames: List<String>,
        val version: String = ""
    )

    private val ID_RE = Regex("^[a-z0-9_-]{2,40}$")

    private fun dir(context: Context): File =
        File(context.applicationContext.filesDir, "jva").apply { if (!exists()) mkdirs() }

    /** Returns an error text or null on success. */
    fun install(context: Context, text: String): String? {
        val o = try { JSONObject(text) } catch (e: Exception) { return "That is not a valid .jva file (JSON expected)." }
        if (o.optInt("jva", 0) < 1) return "Missing \"jva\": 1 at the top of the file."
        val id = o.optString("id", "").trim().lowercase()
        if (!ID_RE.matches(id)) return "\"id\" must be 2-40 characters: a-z, 0-9, _ or -."
        if (o.optString("name", "").isBlank()) return "\"name\" is required."
        if (o.optString("html", "").length > 1_500_000) return "The html part is too big (limit about 1.5 MB)."
        // Installable tools are validated by the existing plugin parser first.
        val tools = o.optJSONArray("tools") ?: JSONArray()
        for (i in 0 until tools.length()) {
            val (plugin, err) = PluginManager.parse(tools.optJSONObject(i)?.toString() ?: "")
            if (plugin == null) return "Tool #" + (i + 1) + ": " + (err ?: "invalid")
        }
        File(dir(context), "$id.jva").writeText(text.trim())
        for (i in 0 until tools.length()) PluginManager.install(context, tools.getJSONObject(i).toString())
        return null
    }

    // Reviewed local apps and skills are isolated from native code, network tools and PC scripts.
    internal fun validateLocalRevision(text: String): String? {
        if (text.length > 1_600_000) return "Plugin is too large."
        val o = try { JSONObject(text) } catch (_: Exception) { return "Invalid plugin JSON." }
        if (o.optInt("jva") != 1 || !ID_RE.matches(o.optString("id"))) return "Invalid plugin ID or format."
        if (o.optString("name").isBlank()) return "Name is required."
        if (o.optString("category") !in setOf("games", "apps", "coding", "tools", "skills")) return "Invalid category."
        if (o.has("tools") || o.has("python")) return "Local revisions cannot add network tools or PC scripts."
        if (o.optString("html").length > 1_500_000 || o.optString("instructions").length > 1500) return "Plugin content exceeds its limit."
        if (o.optString("html").isBlank() && o.optString("instructions").isBlank()) return "No app or skill content."
        if (o.optString("category") in setOf("apps", "games") && o.optString("html").isBlank()) return "App or game HTML is missing."
        return null
    }

    private fun revisionHistory(context: Context) = context.applicationContext
        .getSharedPreferences("jva_local_revision_history", Context.MODE_PRIVATE)

    private fun digest(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }

    private fun atomicWrite(file: File, text: String) {
        val atomic = android.util.AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(text.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
    }

    @Synchronized
    fun installLocalRevision(context: Context, text: String, expectedPrevious: String?): String? {
        validateLocalRevision(text)?.let { return it }
        val id = JSONObject(text).getString("id")
        val file = File(dir(context), "$id.jva")
        return try {
            val previous = if (file.exists()) file.readText() else null
            if (previous != expectedPrevious) return "Plugin changed since preview. Open it again."
            if (previous != null && validateLocalRevision(previous) != null) return "Unsupported existing plugin."
            val prefs = revisionHistory(context)
            val edit = prefs.edit()
            if (previous == null) edit.remove(id) else edit.putString(id, JSONObject()
                .put("previous", previous).put("currentHash", digest(text)).toString())
            if (!edit.commit()) return "Could not save revision history."
            atomicWrite(file, text)
            null
        } catch (_: Exception) { "Could not save the local revision." }
    }

    fun hasLocalRollback(context: Context, id: String): Boolean =
        ID_RE.matches(id) && revisionHistory(context).contains(id)

    @Synchronized
    fun rollbackLocal(context: Context, id: String): String? {
        if (!ID_RE.matches(id)) return "Invalid plugin ID."
        return try {
            val snapshot = revisionHistory(context).getString(id, null) ?: return "No previous revision."
            val o = JSONObject(snapshot)
            val file = File(dir(context), "$id.jva")
            if (!file.exists() || digest(file.readText()) != o.getString("currentHash")) return "Current revision changed; rollback stopped."
            val previous = o.getString("previous")
            if (validateLocalRevision(previous) != null || JSONObject(previous).getString("id") != id) return "Previous revision is invalid."
            atomicWrite(file, previous)
            revisionHistory(context).edit().remove(id).apply()
            null
        } catch (_: Exception) { "Rollback could not be completed." }
    }

    /** Plain-language list of what a plugin can do, shown before it is installed. */
    fun permissionsOf(jva: String): List<String> {
        val out = ArrayList<String>()
        try {
            val o = JSONObject(jva)
            val tools = o.optJSONArray("tools")
            if (tools != null && tools.length() > 0) {
                val hosts = (0 until tools.length()).mapNotNull { try { java.net.URI(tools.getJSONObject(it).optString("url").replace("{{", "").replace("}}", "")).host } catch (e: Exception) { null } }.distinct()
                out.add("use the internet (" + tools.length() + " voice tool(s)" + (if (hosts.isNotEmpty()) ": " + hosts.joinToString() else "") + ")")
            }
            if (o.optString("python").isNotBlank()) out.add("run a script on your PC (you must tap Allow each time)")
            if (o.optString("html").isNotBlank()) out.add("open an offline app / game (no internet, no file access)")
            val ins = o.optString("instructions")
            if (ins.isNotBlank()) out.add("add instructions to Jarvis's brain")
            if (Regex("screen_(tap|swipe|hold)|click_ui_element|press_key", RegexOption.IGNORE_CASE).containsMatchIn(ins)) out.add("let Jarvis control your screen (taps and swipes)")
            if (Regex("pc_|run_command|/run|delete", RegexOption.IGNORE_CASE).containsMatchIn(ins)) out.add("ask Jarvis to act on your PC")
        } catch (e: Exception) { out.add("(could not read the plugin)") }
        return out.ifEmpty { listOf("add a description only") }
    }

    fun installedVersion(context: Context, id: String): String? = list(context).firstOrNull { it.id == id }?.version

    fun remove(context: Context, id: String): Boolean {
        if (!ID_RE.matches(id)) return false
        val f = File(dir(context), "$id.jva")
        if (f.exists()) {
            try {
                val tools = JSONObject(f.readText()).optJSONArray("tools")
                if (tools != null) for (i in 0 until tools.length()) PluginManager.remove(context, tools.getJSONObject(i).optString("name"))
            } catch (e: Exception) { /* ignore */ }
        }
        val deleted = f.delete()
        if (deleted) revisionHistory(context).edit().remove(id).apply()
        return deleted
    }

    fun rawText(context: Context, id: String): String? =
        if (ID_RE.matches(id)) File(dir(context), "$id.jva").takeIf { it.exists() }?.readText() else null

    fun htmlOf(context: Context, id: String): String? = try {
        rawText(context, id)?.let { JSONObject(it).optString("html", "").ifBlank { null } }
    } catch (e: Exception) { null }

    fun list(context: Context): List<Jva> {
        val out = ArrayList<Jva>()
        val files = dir(context).listFiles { f -> f.isFile && f.name.endsWith(".jva") } ?: return out
        for (f in files.sortedBy { it.name }) {
            try {
                val o = JSONObject(f.readText())
                val tools = o.optJSONArray("tools") ?: JSONArray()
                out.add(
                    Jva(
                        o.optString("id"), o.optString("name"), o.optString("category", "tools"), o.optString("description"),
                        o.optString("instructions"), o.optString("html").isNotBlank(), o.optString("python").isNotBlank(),
                        (0 until tools.length()).map { tools.getJSONObject(it).optString("name") },
                        o.optString("version")
                    )
                )
            } catch (e: Exception) { /* skip broken file */ }
        }
        return out
    }

    /** Added to the chat and live-voice prompts: whatever the plugin files say. */
    fun promptBlock(context: Context): String {
        val items = list(context).filter { it.instructions.isNotBlank() }
        if (items.isEmpty()) return ""
        val sb = StringBuilder("[INSTALLED .jva PLUGINS - follow these extra instructions when they apply]\n")
        for (p in items) sb.append("- ").append(p.name).append(" (").append(p.category).append("): ").append(p.instructions.take(1500)).append('\n')
        return sb.toString().trim()
    }

    /** Two-way sync with the paired PC: pulls the PC's plugins the phone lacks, pushes the phone's plugins the PC lacks. */
    suspend fun syncWithPc(context: Context): String {
        if (!PhoneLink.isConfigured(context)) return "Pair the PC first (Settings > PC Control)."
        val listReply = PhoneLink.call(context, "/plugins/list", JSONObject(), 20L)
        if (!listReply.ok) return listReply.text
        val pcIds = HashSet<String>()
        val arr = JSONObject(listReply.text).optJSONArray("plugins") ?: JSONArray()
        for (i in 0 until arr.length()) pcIds.add(arr.getJSONObject(i).optString("id"))
        var pulled = 0
        var pushed = 0
        val mine = list(context).map { it.id }.toSet()
        for (id in pcIds - mine) {
            val r = PhoneLink.call(context, "/plugins/get", JSONObject().put("id", id), 30L)
            if (r.ok && install(context, JSONObject(r.text).optString("content")) == null) pulled++
        }
        for (id in mine - pcIds) {
            val text = rawText(context, id) ?: continue
            val r = PhoneLink.call(context, "/plugins/add", JSONObject().put("name", id).put("content", text), 30L)
            if (r.ok) pushed++
        }
        return "Sync done: $pulled new from the PC, $pushed sent to the PC."
    }
}
