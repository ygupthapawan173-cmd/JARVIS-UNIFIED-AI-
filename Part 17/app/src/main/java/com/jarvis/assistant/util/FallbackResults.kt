package com.jarvis.assistant.util

import java.net.URI
import java.net.URLDecoder

/** Extract the title and snippet within each result, tolerating attribute order and extra classes. */
internal object FallbackResults {
    data class Hit(val title: String, val url: String, var snippet: String = "")

    private val tag = Regex("""(?i)<(a|div|span)\s+([^<>]{1,8192})>""")
    private val attribute = Regex("""(?i)(?:^|\s)(class|href)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
    private val tags = Regex("<[^>]+>")
    private val spaces = Regex("\\s+")

    fun parse(html: String): List<Hit> {
        val results = linkedMapOf<String, Hit>()
        var active: Hit? = null
        for (match in tag.findAll(html)) {
            val attrs = match.groupValues[2]
            if (!attrs.contains("result__")) continue
            var href = ""
            var classes = emptyList<String>()
            for (attr in attribute.findAll(attrs)) {
                val value = attr.groupValues[2].ifEmpty { attr.groupValues[3] }
                if (attr.groupValues[1].equals("href", true)) href = value
                else classes = value.split(spaces)
            }
            val element = match.groupValues[1]
            val title = element.equals("a", true) && "result__a" in classes
            if (title) {
                active = null
                if (results.size == 6) break
            } else if ("result__snippet" !in classes || active == null) continue
            val start = match.range.last + 1
            val end = html.indexOf("</" + element + ">", start, ignoreCase = true)
            if (end < start || end - start > 16_384) continue
            val text = clean(html.substring(start, end))
            if (text.isEmpty()) continue
            if (title) {
                val link = destination(href) ?: continue
                if (link in results) continue
                active = Hit(text, link)
                results[link] = active
            } else {
                active?.snippet = text
                active = null
            }
        }
        return results.values.toList()
    }

    private fun destination(raw: String): String? = runCatching {
        val link = raw.replace("&amp;", "&")
        val full = when {
            link.startsWith("//") -> "https:" + link
            link.startsWith("/l/?") -> "https://duckduckgo.com" + link
            else -> link
        }
        val uri = URI(full)
        fun internalHost(host: String) = host == "duckduckgo.com" || host.endsWith(".duckduckgo.com")
        fun valid(u: URI) = u.scheme?.lowercase() in setOf("http", "https") && u.userInfo == null && !u.host.isNullOrBlank()
        if (!valid(uri)) return null
        if (!internalHost(uri.host.lowercase())) return full
        if (uri.path != "/l/" && uri.path != "/l") return null
        val value = uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("uddg=") } ?: return null
        val target = URLDecoder.decode(value.substringAfter('='), "UTF-8")
        val decoded = URI(target)
        target.takeIf { valid(decoded) && !internalHost(decoded.host.lowercase()) }
    }.getOrNull()

    // Decode a single HTML entity layer; never turn escaped text into a second entity.
    private val entity = Regex("""&(?:#[xX]([0-9a-fA-F]{1,6})|#([0-9]{1,7})|(quot|lt|gt|nbsp|amp));""")
    private fun clean(html: String): String {
        val decoded = entity.replace(html.replace(tags, "")) { match ->
            when (match.groupValues[3]) {
                "quot" -> "\""
                "lt" -> "<"
                "gt" -> ">"
                "nbsp" -> " "
                "amp" -> "&"
                else -> {
                    val code = if (match.groupValues[1].isNotEmpty()) match.groupValues[1].toIntOrNull(16)
                        else match.groupValues[2].toIntOrNull()
                    when {
                        code == null || !Character.isValidCodePoint(code) ||
                            code in 0xD800..0xDFFF || Character.isISOControl(code) -> match.value
                        code == 0xA0 -> " "
                        else -> String(Character.toChars(code))
                    }
                }
            }
        }
        return decoded.replace(spaces, " ").trim()
    }
}
