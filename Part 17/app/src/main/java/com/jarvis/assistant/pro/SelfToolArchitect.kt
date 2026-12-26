package com.jarvis.assistant.pro

import android.content.Context
import com.jarvis.assistant.ai.AiClient
import com.jarvis.assistant.ai.AiMessage
import com.jarvis.assistant.security.SecurityGate
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Self-Coding & Self-Upgrading AI Architect (Wave 2):
 * Lets THOR draft, validate, sandbox-verify, install with SecurityGate approval,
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
            val err = JvaPlugins.validateGeneratedToolDraft(candidate)
            if (err != null) SynthesisValidation(false, id, name, category, error = err)
            else SynthesisValidation(true, id, name, category, normalizedJson = candidate)
        } else {
            val candidate = obj.toString(2)
            val err = JvaPlugins.validateLocalRevision(candidate)
            if (err != null) SynthesisValidation(false, id, name, category, error = err)
            else SynthesisValidation(true, id, name, category, normalizedJson = candidate)
        }
    }

    /** Full autonomous pipeline: draft with AI -> static + policy verify -> SecurityGate approval -> snapshot & install -> smoke verify or rollback. */
    suspend fun synthesizeAndInstall(context: Context, request: String, fastMode: Boolean = false): String {
        val clean = request.trim()
        if (clean.length < 4) return "Usage: /synthesize <describe the tool, helper skill, or mini offline app you want THOR to build>"
        val app = context.applicationContext

        val sys = """
You are THOR's Self-Coding Architect. Generate a complete, self-contained .jva JSON plugin for the user's request.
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
            return "Self-coding synthesis failed: ${e.message}"
        }

        if (!aiReply.ok) return "Self-coding failed: ${aiReply.error}"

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
            return "Self-coding draft failed safety validation: ${prep.error}"
        }

        val allowed = SecurityGate.approve(
            app,
            "Install Self-Coded Capability",
            "${prep.pluginName} (${prep.category}, id=${prep.pluginId})",
            prep.category == "tools"
        )
        if (!allowed) return "Self-coded plugin '${prep.pluginName}' was built and validated, but installation was declined."

        // Save rollback backup if an older version exists
        val jvaDir = File(app.filesDir, "jva")
        val existingFile = File(jvaDir, "${prep.pluginId}.jva")
        val previousSnapshot = if (existingFile.exists()) runCatching { existingFile.readText() }.getOrNull() else null

        val installErr = if (prep.category == "tools" && previousSnapshot == null) {
            JvaPlugins.installReviewedGeneratedToolDraft(app, prep.normalizedJson)
        } else {
            JvaPlugins.install(app, prep.normalizedJson)
        }

        if (installErr != null) {
            // Rollback automatically if prior snapshot existed
            if (previousSnapshot != null) JvaPlugins.install(app, previousSnapshot)
            return "Installation aborted & rolled back safely: $installErr"
        }

        // Post-install verification check
        val verified = JvaPlugins.list(app).any { it.id == prep.pluginId }
        if (!verified) {
            if (previousSnapshot != null) JvaPlugins.install(app, previousSnapshot) else JvaPlugins.remove(app, prep.pluginId)
            return "Post-install verification failed; rolled back '${prep.pluginId}'."
        }

        return "Self-coded & verified '${prep.pluginName}' (${prep.pluginId}) in category '${prep.category}'. Open Settings > Plugins to view or run it."
    }
}
