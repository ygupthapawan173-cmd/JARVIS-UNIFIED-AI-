package com.jarvis.assistant.pro

import com.jarvis.assistant.updates.UpdateManifest
import org.json.JSONObject

internal object PluginReleasePolicy {
    // Store packages use 1, 1.2 or 1.2.3. Unknown labels cannot establish a newer release.
    private fun normalized(version: String): String? {
        val parts = version.trim().replaceFirst(Regex("^[vV]"), "").split('-', limit = 2)
        val numbers = parts.first().split('.')
        if (numbers.size !in 1..3 || numbers.any { !it.matches(Regex("[0-9]{1,9}")) }) return null
        val core = List(3) { numbers.getOrNull(it) ?: "0" }.joinToString(".")
        return core + if (parts.size == 2) "-" + parts[1] else ""
    }

    fun newer(candidate: String, installed: String): Boolean {
        val next = normalized(candidate) ?: return false
        return UpdateManifest.newer(next, if (installed.isBlank()) "0.0.0" else normalized(installed) ?: return false)
    }

    /** Select only missing definitions from the local package, never from the store listing. */
    fun missingDefinitions(
        id: String, text: String, registered: Set<String>, ownedElsewhere: Set<String>
    ): Map<String, String> {
        val item = JSONObject(text)
        require(item.optInt("jva") >= 1 && item.getString("id").trim().lowercase() == id) {
            "Installed plugin identity mismatch."
        }
        val tools = item.getJSONArray("tools")
        val seen = mutableSetOf<String>()
        val missing = linkedMapOf<String, String>()
        for (index in 0 until tools.length()) {
            val tool = tools.getJSONObject(index)
            val name = tool.getString("name").trim()
            require(name.isNotEmpty() && seen.add(name)) { "Invalid or duplicate tool name." }
            require(name !in ownedElsewhere) { "Another plugin owns this tool name." }
            if (name !in registered) missing[name] = tool.toString()
        }
        return missing
    }
}
