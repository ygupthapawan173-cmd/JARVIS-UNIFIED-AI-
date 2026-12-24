package com.jarvis.assistant.ai

import java.net.URI

/** Two different sites are required before a research note is called corroborated. */
object SourceCorroboration {
    fun host(url: String): String = runCatching {
        URI(url.trim()).host?.lowercase()?.removePrefix("www.").orEmpty()
    }.getOrDefault("")

    fun domains(urls: List<String>): Set<String> = urls.map { host(it) }.filter { it.isNotBlank() }.toSet()

    fun notice(urls: List<String>): String = if (domains(urls).size >= 2) {
        "These notes come from " + domains(urls).size + " different sites. Snippets are still not a full-page check."
    } else {
        "Only one site was retrieved. Do not treat this as confirmed."
    }
}
