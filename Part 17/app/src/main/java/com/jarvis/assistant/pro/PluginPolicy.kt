package com.jarvis.assistant.pro

/** Dependency and diagnostic rules for an already installed plugin. */
object PluginPolicy {
    fun missing(requires: List<String>, installed: Set<String>, enabled: Set<String>): String? {
        val missing = requires.filter { it !in installed }
        val disabled = requires.filter { it in installed && it !in enabled }
        if (missing.isEmpty() && disabled.isEmpty()) return null
        return buildString {
            if (missing.isNotEmpty()) append("Missing plugin: ").append(missing.joinToString(", ")).append(". ")
            if (disabled.isNotEmpty()) append("Turn on: ").append(disabled.joinToString(", ")).append(".")
        }.trim()
    }

    fun verified(httpOk: Boolean, body: String): Boolean = httpOk && body.isNotBlank()
}
