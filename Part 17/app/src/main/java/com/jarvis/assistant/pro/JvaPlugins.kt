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

    // Existing installations stay enabled. Updating a package never overrides its switch.
    private fun switches(context: Context) =
        context.applicationContext.getSharedPreferences("jva_activation", Context.MODE_PRIVATE)

    private val mutableRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    internal val revision: kotlinx.coroutines.flow.StateFlow<Long> = mutableRevision

    private fun changed() { mutableRevision.value += 1L }

    internal fun active(id: String, enabled: Boolean, allowed: Boolean): Boolean =
        enabled && allowed && !RetiredPlugins.isRetired(id)

    fun isEnabled(context: Context, id: String): Boolean =
        ID_RE.matches(id) && active(id, switches(context).getBoolean(id, true), QuantProAccess.allowsPlugin(context, id))

    @Synchronized
    fun setEnabled(context: Context, id: String, enabled: Boolean): String? {
        if (!ID_RE.matches(id) || RetiredPlugins.isRetired(id)) return "Invalid plugin."
        if (enabled && !QuantProAccess.allowsPlugin(context, id)) return QuantProAccess.REQUIRED_MESSAGE
        val installed = list(context).firstOrNull { it.id == id } ?: return "Plugin is not installed."
        if (enabled && installed.toolNames.isNotEmpty()) {
            val names = PluginManager.list(context).map { it.name }.toSet()
            if (!names.containsAll(installed.toolNames)) return "Missing tools. Use Repair tools in Plugins."
        }
        val prefs = switches(context)
        val previous = prefs.getBoolean(id, true)
        if (previous == enabled) return null
        if (!prefs.edit().putBoolean(id, enabled).commit()) {
            prefs.edit().putBoolean(id, previous).apply()
            return "Could not save the plugin switch."
        }
        changed()
        return null
    }

    @Synchronized
    fun repairTools(context: Context, id: String): String? {
        if (!ID_RE.matches(id) || RetiredPlugins.isRetired(id)) return "Invalid plugin."
        if (!QuantProAccess.allowsPlugin(context, id)) return QuantProAccess.REQUIRED_MESSAGE
        return try {
            val local = rawText(context, id) ?: return "Plugin is not installed."
            val others = list(context).filter { it.id != id }.flatMap { it.toolNames }.toSet()
            val registered = PluginManager.list(context).map { it.name }.toSet()
            val missing = PluginReleasePolicy.missingDefinitions(id, local, registered, others)
            if (missing.isEmpty()) return null
            for ((name, definition) in missing) {
                val (tool, error) = PluginManager.parse(definition)
                if (tool?.name != name) return error ?: "Invalid tool definition."
            }
            // Only replace files already owned by this package. Keep the .jva and switch untouched.
            PluginManager.installPackageTools(context, missing.keys, missing) {
                val verified = PluginManager.list(context).map { it.name }.toSet()
                check(verified.containsAll(missing.keys)) { "Tool repair verification failed." }
            }
            changed()
            null
        } catch (e: Exception) { e.message ?: "Tool repair failed." }
    }

    internal fun disabledTools(items: List<Jva>, isActive: (String) -> Boolean): Set<String> =
        items.filterNot { isActive(it.id) }.flatMap { it.toolNames }.toSet()

    /** Returns an error text or null on success. */
    @Synchronized
    fun install(context: Context, text: String): String? {
        val o = try { JSONObject(text) } catch (e: Exception) { return "That is not a valid .jva file (JSON expected)." }
        if (o.optInt("jva", 0) < 1) return "Missing \"jva\": 1 at the top of the file."
        val id = o.optString("id", "").trim().lowercase()
        if (!ID_RE.matches(id)) return "\"id\" must be 2-40 characters: a-z, 0-9, _ or -."
        if (RetiredPlugins.isRetired(id)) return RetiredPlugins.MESSAGE
        if (!QuantProAccess.allowsPlugin(context, id)) return QuantProAccess.REQUIRED_MESSAGE
        if (o.optString("name", "").isBlank()) return "\"name\" is required."
        if (o.optString("html", "").length > 1_500_000) return "The html part is too big (limit about 1.5 MB)."
        val tools = o.optJSONArray("tools") ?: JSONArray()
        val definitions = linkedMapOf<String, String>()
        for (i in 0 until tools.length()) {
            val definition = tools.optJSONObject(i)?.toString() ?: ""
            val (plugin, err) = PluginManager.parse(definition)
            if (plugin == null) return "Tool #" + (i + 1) + ": " + (err ?: "invalid")
            if (definitions.put(plugin.name, definition) != null) return "Duplicate tool: " + plugin.name
        }
        return try {
            val items = list(context)
            val previous = items.firstOrNull { it.id == id }?.toolNames.orEmpty().toSet()
            val otherNames = items.filter { it.id != id }.flatMap { it.toolNames }.toSet()
            require(definitions.keys.none { it in otherNames }) { "Another plugin owns this tool name." }
            val target = File(dir(context), "$id.jva")
            PluginManager.installPackageTools(context, previous - otherNames, definitions) {
                atomicWrite(target, text.trim())
                check(target.readText() == text.trim()) { "Plugin write verification failed." }
            }
            changed()
            null
        } catch (e: Exception) { e.message ?: "Plugin installation failed." }
    }

    // Reviewed local apps and skills are isolated from native code, network tools and PC scripts.
    internal fun validateLocalRevision(text: String): String? {
        if (text.length > 1_600_000) return "Plugin is too large."
        val o = try { JSONObject(text) } catch (_: Exception) { return "Invalid plugin JSON." }
        if (o.optInt("jva") != 1 || !ID_RE.matches(o.optString("id"))) return "Invalid plugin ID or format."
        if (RetiredPlugins.isRetired(o.optString("id"))) return RetiredPlugins.MESSAGE
        if (o.optString("name").isBlank()) return "Name is required."
        if (o.optString("category") !in setOf("games", "apps", "coding", "tools", "skills")) return "Invalid category."
        if (o.has("tools") || o.has("python")) return "Local revisions cannot add network tools or PC scripts."
        if (o.optString("html").length > 1_500_000 || o.optString("instructions").length > 1500) return "Plugin content exceeds its limit."
        if (o.optString("html").isBlank() && o.optString("instructions").isBlank()) return "No app or skill content."
        if (o.optString("category") in setOf("apps", "games") && o.optString("html").isBlank()) return "App or game HTML is missing."
        return null
    }

    // A generated network plugin is a draft, never an executable installation.
    // Keep this separate from the existing offline local-revision policy.
    internal fun validateGeneratedToolDraft(text: String): String? = try {
        require(text.toByteArray(Charsets.UTF_8).size <= 1_048_576) { "Plugin draft exceeds 1 MiB." }
        val tokener = org.json.JSONTokener(text)
        val o = tokener.nextValue() as? JSONObject ?: error("Expected a JVA object.")
        require(tokener.nextClean() == '\u0000') { "Unexpected trailing content." }
        require(o.keys().asSequence().toSet() == setOf("jva", "id", "name", "category", "description", "version", "instructions", "tools")) {
            "Only documented tool-draft fields are supported."
        }
        require(o.optInt("jva") == 1 && ID_RE.matches(o.optString("id")) && o.optString("category") == "tools")
        require(!RetiredPlugins.isRetired(o.optString("id"))) { RetiredPlugins.MESSAGE }
        require(o.optString("name").isNotBlank() && o.optString("name").length <= 100)
        require(o.optString("description").isNotBlank() && o.optString("description").length <= 500)
        require(o.optString("instructions").length <= 1500)
        val tools = o.getJSONArray("tools")
        require(tools.length() in 1..32) { "No supported HTTPS tools in draft, or too many tools." }
        val names = mutableSetOf<String>()
        for (i in 0 until tools.length()) {
            val tool = tools.getJSONObject(i)
            require(tool.keys().asSequence().all { it in setOf("name", "description", "method", "url", "params", "required", "response_path", "confirm", "headers", "body") })
            val parsed = PluginManager.parse(tool.toString()).first ?: error("Invalid tool #" + (i + 1))
            require(names.add(parsed.name)) { "Duplicate tool name." }
            require((tool.optJSONObject("params")?.length() ?: 0) <= 8)
            require(tool.optJSONObject("headers")?.keys()?.asSequence()?.all {
                it.equals("Accept", true) || it.equals("Content-Type", true)
            } != false) { "Do not embed credentials or authorization headers." }
            val template = parsed.url
            require(template.startsWith("https://") && template.length <= 2000)
            val authority = template.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore('#')
            require(!authority.contains('{') && !authority.contains('}') && !authority.contains('@'))
            val uri = java.net.URI(template.replace(Regex("\\{\\{\\w+\\}\\}"), "parameter"))
            val host = uri.host?.lowercase(java.util.Locale.ROOT) ?: error("Invalid endpoint host.")
            require(uri.userInfo == null && uri.fragment == null && (uri.port == -1 || uri.port == 443))
            require(host.contains('.') && host.any { it in 'a'..'z' } && !host.endsWith('.') &&
                !host.endsWith(".local") && !host.endsWith(".internal") && !host.endsWith(".localhost"))
            require(Regex("\\{\\{(\\w+)\\}\\}").findAll(template + " " + parsed.body).all {
                match -> parsed.params.any { it.name == match.groupValues[1] }
            }) { "Undeclared template parameter." }
            require(tool.optBoolean("confirm", false)) { "Generated executable tools require explicit execution review." }
        }
        null
    } catch (e: Exception) { e.message ?: "Invalid generated plugin draft." }

    internal fun generatedToolNames(text: String): List<String> {
        validateGeneratedToolDraft(text)?.let { error(it) }
        val tools = JSONObject(text).getJSONArray("tools")
        return (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
    }

    internal fun requireNewToolIdentity(id: String, names: List<String>, installedIds: Set<String>, installedTools: Set<String>) {
        require(id !in installedIds) { "Plugin ID already exists. No existing plugin was replaced." }
        require(names.none { it in installedTools }) { "A tool name already exists. No existing tool was replaced." }
    }

    @Synchronized
    fun installReviewedGeneratedToolDraft(context: Context, text: String): String? {
        return try {
            val names = generatedToolNames(text)
            val o = JSONObject(text)
            val id = o.getString("id")
            val existing = list(context)
            requireNewToolIdentity(id, names, existing.map { it.id }.toSet(),
                (existing.flatMap { it.toolNames } + PluginManager.list(context).map { it.name }).toSet())
            val target = File(dir(context), id + ".jva")
            require(!target.exists() && !File(target.path + ".bak").exists() && !File(target.path + ".new").exists()) {
                "Plugin ID already exists."
            }
            val tools = o.getJSONArray("tools")
            val definitions = (0 until tools.length()).map { tools.getJSONObject(it).toString() }
            PluginManager.installNewReviewedBatch(context, definitions) {
                try {
                    atomicWrite(target, text)
                    check(target.readText(Charsets.UTF_8) == text) { "Plugin write verification failed." }
                } catch (e: Exception) {
                    android.util.AtomicFile(target).delete()
                    throw e
                }
            }
            changed()
            null
        } catch (e: Exception) {
            e.message ?: "Could not install reviewed plugin."
        }
    }

    // Imported and hybrid public tool packages may contain an offline HTML editor.
    // Preserve that HTML exactly during tool revisions; do not send it to the coding provider.
    internal fun toolRevisionSource(text: String): String {
        require(text.toByteArray(Charsets.UTF_8).size <= 1_048_576)
        val tokener = org.json.JSONTokener(text)
        val original = tokener.nextValue() as? JSONObject ?: error("Expected a plugin object.")
        require(tokener.nextClean() == '\u0000')
        require(original.keys().asSequence().all {
            it in setOf("jva", "id", "name", "category", "description", "version", "instructions", "tools", "html")
        }) { "Unsupported package fields; PC scripts cannot use this revision workflow." }
        require(original.optInt("jva") == 1 && original.optString("category", "tools") == "tools")
        require(!original.has("html") || original.opt("html") is String)
        require(original.optString("html").length <= 1_000_000)
        val projected = JSONObject(original.toString())
        projected.remove("html")
        if (!projected.has("category")) projected.put("category", "tools")
        if (!projected.has("description")) projected.put("description", projected.optString("name"))
        if (!projected.has("version")) projected.put("version", "1")
        if (!projected.has("instructions")) projected.put("instructions", "")
        val tools = projected.getJSONArray("tools")
        for (i in 0 until tools.length()) {
            val tool = tools.getJSONObject(i)
            val parsed = PluginManager.parse(tool.toString()).first ?: error("Invalid existing tool.")
            require(parsed.confirm || parsed.method == "GET") { "Unreviewed write tool is not eligible." }
            val url = java.net.URLDecoder.decode(parsed.url, "UTF-8")
            require(!Regex("(?i)[?&](?:api[_-]?key|access[_-]?token|token|secret|password|signature|auth|key)=").containsMatchIn(url)) {
                "Remove credential-bearing URLs before using AI revision."
            }
        }
        val validation = JSONObject(projected.toString())
        val checks = validation.getJSONArray("tools")
        for (i in 0 until checks.length()) checks.getJSONObject(i).put("confirm", true)
        validateGeneratedToolDraft(validation.toString())?.let { error(it) }
        return projected.toString()
    }

    internal fun validateExistingToolPackage(text: String): String? = try {
        require(!RetiredPlugins.isRetired(JSONObject(text).optString("id"))) { RetiredPlugins.MESSAGE }
        toolRevisionSource(text)
        null
    } catch (e: Exception) { e.message ?: "Unsupported tool package." }

    private fun toolDefinitions(text: String): Map<String, String> {
        validateExistingToolPackage(text)?.let { error(it) }
        val tools = JSONObject(text).getJSONArray("tools")
        return (0 until tools.length()).associate { index ->
            val tool = tools.getJSONObject(index)
            tool.getString("name") to tool.toString()
        }
    }

    internal fun validateToolRevision(previous: String, next: String): String? =
        validateToolRevision(previous, next, false)

    private fun validateToolRevision(previous: String, next: String, restore: Boolean): String? = try {
        val before = toolDefinitions(previous)
        val after = toolDefinitions(next)
        val old = JSONObject(previous)
        val revised = JSONObject(next)
        require(old.getString("id") == revised.getString("id")) { "Plugin ID must be preserved." }
        require(before.keys == after.keys) { "Existing tool names must be preserved; create a separate plugin for new tools." }
        require(old.has("html") == revised.has("html") && old.optString("html") == revised.optString("html")) {
            "Existing offline HTML must be preserved."
        }
        for ((name, definition) in after) {
            val tool = PluginManager.parse(definition).first ?: error("Invalid revised tool.")
            require(tool.confirm || (tool.method == "GET" && (restore || definition == before.getValue(name)))) {
                "Changed tools require execution confirmation."
            }
        }
        require(old.toString() != revised.toString()) { "No revision changes." }
        null
    } catch (e: Exception) { e.message ?: "Unsupported tool revision." }

    // HTML-only changes are a separate reviewed operation. The installed tool
    // definitions, metadata and execution policy must remain byte-for-byte equivalent.
    internal fun validateHybridHtmlRevision(previous: String, next: String): String? = try {
        validateExistingToolPackage(previous)?.let { error(it) }
        validateExistingToolPackage(next)?.let { error(it) }
        val before = JSONObject(previous)
        val after = JSONObject(next)
        require(before.optString("html").isNotBlank() && after.optString("html").isNotBlank()) {
            "An existing offline HTML editor is required."
        }
        require(before.getString("html") != after.getString("html")) { "No HTML changes." }
        before.remove("html")
        after.remove("html")
        require(canonicalToolJson(before) == canonicalToolJson(after)) {
            "HTML-only revision cannot change tool definitions, identity or instructions."
        }
        null
    } catch (e: Exception) { e.message ?: "Invalid offline HTML revision." }

    internal fun mergeHybridHtmlRevision(previous: String, generated: String): String {
        val tokener = org.json.JSONTokener(generated)
        val result = tokener.nextValue() as? JSONObject ?: error("Expected an HTML revision object.")
        require(tokener.nextClean() == '\u0000' && result.keys().asSequence().toSet() == setOf("html")) {
            "Only the HTML field may be generated."
        }
        require(result.opt("html") is String) { "HTML must be a string." }
        val html = result.getString("html").trim()
        require(html.length in 1..1_000_000 &&
            Regex("(?is)<html(?:\\s|>)").containsMatchIn(html) &&
            Regex("(?i)</html\\s*>").containsMatchIn(html)) {
            "Return a complete offline HTML document."
        }
        val merged = JSONObject(previous).put("html", html).toString(2)
        validateHybridHtmlRevision(previous, merged)?.let { error(it) }
        return merged
    }

    internal fun validateReviewedToolRevision(previous: String, next: String): String? =
        validateReviewedToolRevision(previous, next, false)

    private fun validateReviewedToolRevision(previous: String, next: String, restore: Boolean): String? {
        return try {
            val before = JSONObject(previous)
            val after = JSONObject(next)
            if (before.has("html") != after.has("html") || before.optString("html") != after.optString("html")) {
                validateHybridHtmlRevision(previous, next)
            } else validateToolRevision(previous, next, restore)
        } catch (e: Exception) { e.message ?: "Invalid plugin revision." }
    }

    internal fun mergeToolRevision(previous: String, generated: String): String {
        val before = toolDefinitions(previous)
        validateGeneratedToolDraft(generated)?.let { error(it) }
        val next = JSONObject(generated)
        val tools = next.getJSONArray("tools")
        for (i in 0 until tools.length()) {
            val tool = tools.getJSONObject(i)
            val original = before[tool.getString("name")] ?: continue
            val prior = JSONObject(original)
            val normalized = JSONObject(original).put("confirm", true)
            // Compare JSON values structurally rather than relying on the model's field ordering.
            if (canonicalToolJson(normalized) == canonicalToolJson(tool)) tools.put(i, prior)
        }
        val old = JSONObject(previous)
        if (old.has("html")) next.put("html", old.getString("html"))
        val merged = next.toString(2)
        validateToolRevision(previous, merged)?.let { error(it) }
        return merged
    }

    private fun canonicalToolJson(value: Any?): String = when (value) {
        is JSONObject -> value.keys().asSequence().sorted().joinToString(",", "{", "}") {
            JSONObject.quote(it) + ":" + canonicalToolJson(value.get(it))
        }
        is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canonicalToolJson(value.get(it)) }
        is String -> JSONObject.quote(value)
        else -> value?.toString() ?: "null"
    }

    @Synchronized
    fun installReviewedToolRevision(context: Context, expectedPrevious: String, next: String): String? =
        installReviewedToolRevision(context, expectedPrevious, next, false)

    private fun installReviewedToolRevision(context: Context, expectedPrevious: String, next: String, restore: Boolean): String? {
        return try {
            validateReviewedToolRevision(expectedPrevious, next, restore)?.let { error(it) }
            val id = JSONObject(next).getString("id")
            val file = File(dir(context), id + ".jva")
            require(file.isFile && file.readText(Charsets.UTF_8) == expectedPrevious) { "Plugin changed since review. Reopen it." }
            require(!File(file.path + ".bak").exists() && !File(file.path + ".new").exists())
            val before = toolDefinitions(expectedPrevious)
            val after = toolDefinitions(next)
            require(list(context).filter { it.id != id }.none { plugin -> plugin.toolNames.any { it in before.keys } }) {
                "A different plugin also owns one of these tools."
            }
            val prefs = revisionHistory(context)
            val key = "tool:" + id
            val oldHistory = prefs.getString(key, null)
            val history = JSONObject().put("previous", expectedPrevious).put("currentHash", digest(next)).toString()
            PluginManager.replaceReviewedBatch(context, before, after, restore) {
                try {
                    check(prefs.edit().putString(key, history).commit()) { "Could not save previous revision." }
                    atomicWrite(file, next)
                    check(file.readText(Charsets.UTF_8) == next) { "Plugin revision write verification failed." }
                } catch (e: Exception) {
                    val restoredFile = runCatching { atomicWrite(file, expectedPrevious) }.isSuccess
                    val restoredHistory = prefs.edit().let { editor ->
                        if (oldHistory == null) editor.remove(key) else editor.putString(key, oldHistory)
                    }.commit()
                    check(restoredFile && restoredHistory) { "Plugin revision recovery incomplete." }
                    throw e
                }
            }
            changed()
            null
        } catch (e: Exception) { e.message ?: "Tool revision failed." }
    }

    fun hasToolRollback(context: Context, id: String): Boolean =
        ID_RE.matches(id) && revisionHistory(context).contains("tool:" + id)

    @Synchronized
    fun rollbackToolRevision(context: Context, id: String): String? {
        return try {
            require(ID_RE.matches(id))
            val current = rawText(context, id) ?: error("Plugin missing.")
            val record = JSONObject(revisionHistory(context).getString("tool:" + id, null) ?: error("No previous tool revision."))
            require(record.getString("currentHash") == digest(current)) { "Plugin changed since revision; restore stopped." }
            installReviewedToolRevision(context, current, record.getString("previous"), true)
        } catch (e: Exception) { e.message ?: "Tool restore failed." }
    }

    fun latestGeneratedToolDraft(context: Context, revisionId: String? = null): File? =
        File(context.applicationContext.filesDir, "jva_drafts").listFiles()
            ?.filter { it.isFile && Regex("[a-z0-9_-]{2,40}-[0-9a-f]{12}\\.jva").matches(it.name) && it.length() in 1L..1_048_576L }
            ?.filter { file ->
                runCatching {
                    val text = file.readText(Charsets.UTF_8)
                    if (revisionId == null) validateGeneratedToolDraft(text) == null
                    else JSONObject(text).optString("id") == revisionId && validateExistingToolPackage(text) == null
                }.getOrDefault(false)
            }
            ?.maxByOrNull { it.lastModified() }

    fun saveGeneratedToolDraft(context: Context, text: String, expectedPrevious: String? = null): File {
        val validation = if (expectedPrevious == null) validateGeneratedToolDraft(text)
            else validateReviewedToolRevision(expectedPrevious, text)
        validation?.let { error(it) }
        val id = JSONObject(text).getString("id")
        val folder = File(context.applicationContext.filesDir, "jva_drafts")
        check(folder.isDirectory || folder.mkdirs()) { "Could not create draft storage." }
        val target = File(folder, id + "-" + digest(text).take(12) + ".jva")
        atomicWrite(target, text)
        return target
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

    internal fun verifiedSwap(write: () -> Unit, verify: () -> Boolean, restore: () -> Unit): Boolean =
        try {
            write()
            check(verify())
            true
        } catch (_: Exception) {
            restore()
            false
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
            val history = prefs.getString(id, null)
            val edit = prefs.edit()
            if (previous == null) edit.remove(id) else edit.putString(id, JSONObject()
                .put("previous", previous).put("currentHash", digest(text)).toString())
            val installed = verifiedSwap(
                write = {
                    check(edit.commit())
                    atomicWrite(file, text)
                },
                verify = { file.readText() == text && list(context).any { it.id == id } },
                restore = {
                    if (previous == null) android.util.AtomicFile(file).delete() else atomicWrite(file, previous)
                    check(if (previous == null) !file.exists() else file.readText() == previous)
                    check(prefs.edit().putString(id, history).commit())
                }
            )
            if (!installed) return "Verification failed. Previous state restored."
            changed()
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
            changed()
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

    @Synchronized
    fun remove(context: Context, id: String): Boolean {
        if (!ID_RE.matches(id)) return false
        val f = File(dir(context), "$id.jva")
        val packages = list(context)
        val own = runCatching {
            val tools = JSONObject(f.readText()).optJSONArray("tools") ?: JSONArray()
            (0 until tools.length()).map { tools.getJSONObject(it).optString("name").trim() }
        }.getOrDefault(emptyList())
        val shared = packages.filter { it.id != id }.flatMap { it.toolNames }.toSet()
        val deleted = try {
            PluginManager.installPackageTools(context, own.toSet() - shared, emptyMap()) {
                check(f.delete()) { "Could not remove plugin." }
            }
            true
        } catch (_: Exception) { false }
        if (deleted) {
            switches(context).edit().remove(id).apply()
            revisionHistory(context).edit().remove(id).remove("tool:" + id).apply()
            changed()
        }
        return deleted
    }

    /** Remove only retired packages and their own revision/draft remnants. Run on app startup. */
    @Synchronized
    fun purgeRetired(context: Context) {
        val folder = dir(context)
        val ids = mutableSetOf<String>()
        folder.listFiles()?.forEach { f ->
            val id = f.name.substringBefore(".jva")
            if (ID_RE.matches(id) && RetiredPlugins.isRetired(id)) ids.add(id)
        }
        val history = revisionHistory(context)
        history.all.keys.forEach { key ->
            val id = key.removePrefix("tool:")
            if (ID_RE.matches(id) && RetiredPlugins.isRetired(id)) ids.add(id)
        }
        for (id in ids) {
            runCatching { remove(context, id) }
            android.util.AtomicFile(File(folder, "$id.jva")).delete()
            history.edit().remove(id).remove("tool:" + id).apply()
        }
        File(context.applicationContext.filesDir, "jva_drafts").listFiles()?.forEach { file ->
            val id = file.name.substringBefore(".jva").substringBeforeLast("-")
            if (file.isFile && ID_RE.matches(id) && RetiredPlugins.isRetired(id)) {
                runCatching { file.delete() }
            }
        }
    }

    fun rawText(context: Context, id: String): String? =
        if (ID_RE.matches(id) && !RetiredPlugins.isRetired(id)) File(dir(context), "$id.jva").takeIf { it.exists() }?.readText() else null

    fun htmlOf(context: Context, id: String): String? = try {
        if (!isEnabled(context, id)) null else rawText(context, id)?.let { JSONObject(it).optString("html", "").ifBlank { null } }
    } catch (e: Exception) { null }

    @Synchronized
    fun list(context: Context): List<Jva> {
        val out = ArrayList<Jva>()
        val files = dir(context).listFiles { f -> f.isFile && f.name.endsWith(".jva") } ?: return out
        for (f in files.sortedBy { it.name }) {
            try {
                val o = JSONObject(f.readText())
                if (RetiredPlugins.isRetired(o.optString("id")) || RetiredPlugins.isRetired(f.nameWithoutExtension)) continue
                val tools = o.optJSONArray("tools") ?: JSONArray()
                out.add(
                    Jva(
                        f.nameWithoutExtension, o.optString("name"), o.optString("category", "tools"), o.optString("description"),
                        o.optString("instructions"), o.optString("html").isNotBlank(), o.optString("python").isNotBlank(),
                        (0 until tools.length()).map { tools.getJSONObject(it).optString("name").trim() },
                        o.optString("version")
                    )
                )
            } catch (e: Exception) { /* skip broken file */ }
        }
        return out
    }

    /** Chat and live voice share the same activation filter. */
    fun promptBlock(context: Context): String = promptFor(list(context)) { isEnabled(context, it) }

    internal fun promptFor(installed: List<Jva>, isActive: (String) -> Boolean): String {
        val items = installed.filter { it.instructions.isNotBlank() && isActive(it.id) }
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
