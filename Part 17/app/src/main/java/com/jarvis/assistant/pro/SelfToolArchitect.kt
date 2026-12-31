package com.jarvis.assistant.pro

import android.content.Context
import com.jarvis.assistant.ai.AiClient
import com.jarvis.assistant.ai.AiMessage
import com.jarvis.assistant.security.SecurityGate
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.Locale

/**
 * Self-Coding & Self-Upgrading AI Architect (Wave 2):
 * Lets ULTRON draft, validate, sandbox-verify, install with SecurityGate approval,
 * and automatically roll back custom .jva capabilities cleanly on failure.
 */
object SelfToolArchitect {

    data class SynthesisValidation(
        val valid: Boolean,
        val pluginId: String = "",
        val pluginName: String = "",
        val category: String = "",
        val normalizedJson: String = "",
        val error: String = ""
    )

    internal fun extractJsonObject(raw: String): String {
        val cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        return if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
    }

    /** Validates and hardens a generated .jva skill/tool/app draft without mutating device state. */
    internal fun validateAndPrepare(raw: String): SynthesisValidation {
        val jsonStr = extractJsonObject(raw)
        val obj = try {
            JSONObject(jsonStr)
        } catch (e: Exception) {
            return SynthesisValidation(false, error = "Invalid JSON draft: ${e.message}")
        }

        if (obj.optInt("jva", 0) != 1) obj.put("jva", 1)
        val name = obj.optString("name", "").trim()
        if (name.isBlank()) return SynthesisValidation(false, error = "Draft missing plugin name.")

        val rawId = obj.optString("id", "").trim().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9_-]+"), "_").trim('_', '-')
            .take(36)
        val id = if (rawId.length >= 2) rawId else "auto_${name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").take(24)}".trimEnd('_')
        obj.put("id", id)
        if (!obj.has("version")) obj.put("version", "1.0")

        val category = obj.optString("category", "skills").trim().lowercase(Locale.ROOT)
        obj.put("category", category)

        // Ensure strict validation rules based on package type
        return if (category == "tools" && obj.has("tools")) {
            val tools = obj.optJSONArray("tools") ?: JSONArray()
            for (i in 0 until tools.length()) {
                val t = tools.optJSONObject(i) ?: continue
                // Require explicit execution confirmation on AI-synthesized network tools
                t.put("confirm", true)
            }
            if (!obj.has("description")) obj.put("description", name)
            if (!obj.has("instructions")) obj.put("instructions", "")
            val candidate = obj.toString(2)
            val err = JvaPlugins.validateGeneratedToolDraft(candidate) ?: probeDraft(candidate)
            if (err != null) SynthesisValidation(false, id, name, category, error = err)
            else SynthesisValidation(true, id, name, category, normalizedJson = candidate)
        } else {
            val candidate = obj.toString(2)
            val err = JvaPlugins.validateLocalRevision(candidate) ?: probeDraft(candidate)
            if (err != null) SynthesisValidation(false, id, name, category, error = err)
            else SynthesisValidation(true, id, name, category, normalizedJson = candidate)
        }
    }

    internal fun probeDraft(text: String): String? = try {
        val o = JSONObject(text)
        when (o.optString("category")) {
            "tools" -> {
                val tools = o.getJSONArray("tools")
                for (i in 0 until tools.length()) {
                    val tool = tools.getJSONObject(i)
                    val parsed = requireNotNull(PluginManager.parse(tool.toString()).first)
                    require((tool.optJSONArray("required")?.length() ?: 0) == parsed.required.size)
                    require(PluginManager.probe(parsed))
                }
            }
            "apps", "games" -> {
                val html = o.getString("html")
                require(Regex("""(?is)<html\b.*<body\b[^>]*>.+</body\s*>.*</html\s*>""").containsMatchIn(html))
            }
            else -> require(o.optString("instructions").isNotBlank())
        }
        null
    } catch (_: Exception) { "Local test failed. Check input parameters, request body or offline content." }

    data class InstallResult(val ok: Boolean, val message: String)

    /** Full autonomous pipeline: draft with AI -> static + policy verify -> SecurityGate approval -> snapshot & install -> smoke verify or rollback. */
    suspend fun synthesizeAndInstall(context: Context, request: String, fastMode: Boolean = false) =
        install(context,request,fastMode).message

    suspend fun install(context: Context, request: String, fastMode: Boolean = false): InstallResult {
        val clean = request.trim()
        if (clean.length < 4) return InstallResult(false, "Usage: /synthesize <describe the tool, helper skill, or mini offline app you want ULTRON to build>")
        val app = context.applicationContext

        val sys = """
You are ULTRON's Self-Coding Architect. Generate a complete, self-contained .jva JSON plugin for the user's request.
Output ONLY a raw JSON object (no prose). Choose ONE format:
Format A (HTTPS API tool package):
{"jva":1,"id":"short_snake_id","name":"Readable Name","category":"tools","description":"what it does","version":"1.0","instructions":"when to use","tools":[{"name":"plugin_action_name","description":"...","method":"GET","url":"https://api.example.com/data?q={{query}}","params":{"query":"string"},"required":["query"],"confirm":true}]}
Format B (Offline Skill / Mini HTML App):
{"jva":1,"id":"short_snake_id","name":"Readable Name","category":"skills","description":"...","version":"1.0","instructions":"clear step-by-step instructions (max 1400 chars)","html":"optional minimal self-contained <!DOCTYPE html>... if category is apps"}
Rules: HTTPS only for tools, no hardcoded keys/tokens, max 8 params, id lowercase [a-z0-9_-] 2-36 chars.
""".trimIndent()

        val aiReply = try {
            AiClient.chat(app, sys, listOf(AiMessage("user", clean)), strong = !fastMode, forceFast = fastMode)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return InstallResult(false, "Self-coding synthesis failed: ${e.message}")
        }

        if (!aiReply.ok) return InstallResult(false, "Self-coding failed: ${aiReply.error}")

        var prep = validateAndPrepare(aiReply.text!!)
        if (!prep.valid) {
            // One automatic self-repair retry feeding validator diagnostics back to the model
            val fix = AiClient.chat(
                app,
                "$sys\n\nPREVIOUS VALIDATION ERROR: ${prep.error}. Fix the JSON strictly.",
                listOf(AiMessage("user", "REQUEST: $clean\n\nBAD DRAFT:\n${aiReply.text}")),
                strong = !fastMode,
                forceFast = fastMode
            )
            if (fix.ok) prep = validateAndPrepare(fix.text!!)
        }

        if (!prep.valid) {
            return InstallResult(false, "Self-coding draft failed safety validation: ${prep.error}")
        }

        val id = prep.pluginId
        val previous = JvaPlugins.rawText(app, id)
        val candidate = prep.normalizedJson
        if (previous != null && prep.category == "tools")
            JvaPlugins.validateReviewedToolRevision(previous,candidate)?.let { return InstallResult(false,it) }
        val permissions = JvaPlugins.permissionsOf(candidate).joinToString("\n")
        val action = if (previous == null) "Install" else "Replace"
        if (!SecurityGate.approve(app, "$action plugin", "${prep.pluginName} · $id\n$permissions", true))
            return InstallResult(false,"Installation declined.")
        currentCoroutineContext().ensureActive()
        return synchronized(JvaPlugins) {
            if (JvaPlugins.rawText(app,id) != previous)
                return@synchronized InstallResult(false,"Plugin changed during review. Reopen it.")
            val network = prep.category == "tools"
            val error = when {
                !network -> JvaPlugins.installLocalRevision(app,candidate,previous)
                previous == null -> JvaPlugins.installReviewedGeneratedToolDraft(app,candidate)
                else -> JvaPlugins.installReviewedToolRevision(app,previous,candidate)
            }
            if (error != null) return@synchronized InstallResult(false,"Install stopped: $error")
            val verified = runCatching { verify(app,id,candidate) }.getOrDefault(false)
            if (verified) InstallResult(true,"Installed ${prep.pluginName}. Local integration checks passed. No external API was called by the test.")
            else {
                val restored = runCatching {
                    val rolledBack = when {
                        previous == null -> JvaPlugins.remove(app,id)
                        network -> JvaPlugins.rollbackToolRevision(app,id) == null
                        else -> JvaPlugins.rollbackLocal(app,id) == null
                    }
                    rolledBack && JvaPlugins.rawText(app,id) == previous && when {
                        !network -> true
                        previous == null -> PluginManager.list(app).none { it.name in JvaPlugins.generatedToolNames(candidate) }
                        else -> registryMatches(app,previous)
                    }
                }.getOrDefault(false)
                InstallResult(false, if (restored) "Local test failed. Previous state restored."
                    else "Local test failed. Recovery could not be verified. Review Plugins.")
            }
        }
    }

    private fun verify(c: Context, id: String, expected: String): Boolean {
        if (JvaPlugins.rawText(c,id) != expected || probeDraft(expected) != null) return false
        val item = JvaPlugins.list(c).singleOrNull { it.id == id } ?: return false
        if (item.category == "tools") return registryMatches(c,expected) &&
            (!JvaPlugins.isEnabled(c,id) || item.toolNames.all { PluginManager.handles(c,"plugin_$it") })
        if (item.hasHtml && JvaPlugins.isEnabled(c,id)) return JvaPlugins.htmlOf(c,id) == JSONObject(expected).getString("html")
        return JvaPlugins.promptFor(listOf(item)) { true }.contains(item.instructions) && item.instructions.isNotBlank()
    }

    private fun registryMatches(c: Context, text: String): Boolean {
        val tools = JSONObject(text).getJSONArray("tools")
        val installed = PluginManager.list(c)
        return (0 until tools.length()).all { i ->
            val parsed = PluginManager.parse(tools.getJSONObject(i).toString()).first ?: return@all false
            val live = installed.singleOrNull { it.name == parsed.name } ?: return@all false
            live.method == parsed.method && live.url == parsed.url && live.headers == parsed.headers &&
                live.body == parsed.body && live.required == parsed.required && live.confirm == parsed.confirm &&
                live.params.map { it.name to it.type } == parsed.params.map { it.name to it.type } &&
                live.responsePath == parsed.responsePath
        }
    }
}
