package com.jarvis.assistant.util

import android.util.Log
import com.jarvis.assistant.JarvisApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Live web research.
 *  1. Gemini with Google Search grounding (uses the Gemini API key saved in Settings).
 *  2. If that fails for any reason, a plain DuckDuckGo results list so the user still gets something.
 * The returned [SearchResult.detail] always carries the technical reason when something failed.
 */
object WebSearchEngine {

    private const val TAG = "WebSearchEngine"

    data class Source(val title: String, val uri: String)

    data class SearchResult(
        val answer: String,
        val sources: List<Source>,
        val error: String? = null,
        val detail: String? = null,
        /** True when the answer is a raw result list because Gemini search was unavailable. */
        val fallback: Boolean = false
    )

    private val ddgClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .callTimeout(9, TimeUnit.SECONDS)
        .build()

    suspend fun search(query: String, detailed: Boolean): SearchResult {
        val apiKey = try { JarvisApp.instance.preferences.apiKey } catch (e: Exception) { "" }

        val instruction = if (detailed) {
            "You are a research assistant. Search the web and write a thorough but well organised report: " +
                "short intro, key facts with dates and numbers, differing viewpoints if any, and a one-line conclusion. " +
                "Reply in the same language as the question. Do not paste URLs in the text."
        } else {
            "You are a fast web assistant. Search the web and answer in at most 5 short sentences or bullets with the most " +
                "important and most recent facts (include dates and numbers when relevant). " +
                "Reply in the same language as the question. Do not paste URLs in the text."
        }

        // Part 12: with ChatGPT / Claude / OpenRouter the live results come from DuckDuckGo and the active AI writes the answer.
        val appContext = JarvisApp.instance
        val provider = com.jarvis.assistant.ai.AiSettings.active(appContext)
        if (provider != com.jarvis.assistant.ai.AiProvider.GEMINI) {
            val raw = fallbackSearch(query, "search through " + provider.label)
            if (raw.error != null) return raw
            val written = com.jarvis.assistant.ai.AiClient.chat(
                appContext, instruction,
                listOf(com.jarvis.assistant.ai.AiMessage("user", "Question: " + query + "\n\nWeb results found just now:\n" + raw.answer)),
                provider, strong = detailed
            )
            return if (written.ok) raw.copy(answer = written.text!!, fallback = false) else raw
        }

        val body = JSONObject().apply {
            put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", instruction))))
            put("contents", JSONArray().put(
                JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", query)))
            ))
            put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            // Thinking models count their thoughts inside this limit, so keep it generous.
            put("generationConfig", JSONObject().put("maxOutputTokens", if (detailed) 8192 else 4096))
        }

        val reply = GeminiRest.generate(apiKey, body, budgetMs = 34_000L, strong = detailed)
        if (reply.json != null) {
            val parsed = parse(reply.json)
            if (parsed.error == null) return parsed
            Log.w(TAG, "Gemini answered without text: " + parsed.error)
            return fallbackSearch(query, parsed.error + " (model " + reply.model + ")")
        }

        if (reply.error == "BLOCKED") return SearchResult("", emptyList(), reply.detail ?: "Request blocked by provider policy.")
        val friendly = when (reply.error) {
            "NO_KEY" -> "No Gemini API key is saved. Ask the user to add it in Settings."
            "KEY" -> "Google rejected the Gemini API key. Ask the user to check it in Settings."
            else -> "Web search is not reachable right now."
        }
        // A bad key will fail the fallback too only if it needs the key, so always try it.
        val fb = fallbackSearch(query, reply.detail ?: friendly)
        return if (fb.error == null) fb else fb.copy(error = friendly)
    }

    // Public discovery is research only; no package downloads, installation or execution.
    internal data class RegistryHit(val name: String, val url: String, val detail: String)
    private data class RegistryResult(val provider: String, val hits: List<RegistryHit>, val error: String? = null)
    private val discoveryClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    private val registries = listOf("GitHub", "npm", "Maven")

    internal fun registryUrl(provider: String, query: String, page: Int): String {
        require(query.isNotBlank() && query.length <= 300 && page in 1..100)
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return when (provider) {
            "GitHub" -> "https://api.github.com/search/repositories?q=$q&per_page=5&page=$page"
            "npm" -> "https://registry.npmjs.org/-/v1/search?text=$q&size=5&from=" + ((page - 1) * 5)
            "Maven" -> "https://search.maven.org/solrsearch/select?q=$q&rows=5&wt=json&start=" + ((page - 1) * 5)
            else -> error("Unknown public registry.")
        }
    }

    internal fun registryHits(provider: String, payload: JSONObject): List<RegistryHit> {
        val rows = when (provider) {
            "GitHub" -> payload.optJSONArray("items")
            "npm" -> payload.optJSONArray("objects")
            "Maven" -> payload.optJSONObject("response")?.optJSONArray("docs")
            else -> null
        } ?: error("Unexpected registry response.")
        fun field(value: String, max: Int = 180): String =
            value.replace(Regex("[\\p{Cntrl}]"), " ").trim().take(max)
        val hits = mutableListOf<RegistryHit>()
        for (i in 0 until minOf(rows.length(), 5)) {
            val row = rows.optJSONObject(i) ?: continue
            val hit = when (provider) {
                "GitHub" -> {
                    val name = row.optString("full_name")
                    if (!Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+").matches(name) || row.optBoolean("private", true)) continue
                    RegistryHit(name, "https://github.com/" + name,
                        field(row.optString("description", "")) +
                            " | stars=" + row.optLong("stargazers_count") +
                            " | license=" + field(row.optJSONObject("license")?.optString("spdx_id").orEmpty().ifBlank { "unknown" }, 50) +
                            " | updated=" + field(row.optString("pushed_at", ""), 30) +
                            " | archived=" + row.optBoolean("archived"))
                }
                "npm" -> {
                    val pkg = row.optJSONObject("package") ?: continue
                    val name = pkg.optString("name")
                    if (!Regex("(?:@[A-Za-z0-9_.-]+/)?[A-Za-z0-9_.-]+").matches(name)) continue
                    RegistryHit(name, "https://www.npmjs.com/package/" + name,
                        field(pkg.optString("description", "")) + " | version=" + field(pkg.optString("version", ""), 50))
                }
                "Maven" -> {
                    val group = row.optString("g")
                    val artifact = row.optString("a")
                    if (!Regex("[A-Za-z0-9_.-]+").matches(group) || !Regex("[A-Za-z0-9_.-]+").matches(artifact)) continue
                    RegistryHit("$group:$artifact", "https://central.sonatype.com/artifact/$group/$artifact",
                        "Latest indexed version=" + field(row.optString("latestVersion", ""), 80))
                }
                else -> continue
            }
            if (hits.none { it.url == hit.url }) hits.add(hit)
        }
        return hits
    }

    private suspend fun searchRegistry(provider: String, query: String, page: Int): RegistryResult =
        withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url(registryUrl(provider, query, page))
                    .header("Accept", "application/json").header("User-Agent", "JARVIS-ToolDiscovery").build()
                discoveryClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext RegistryResult(provider, emptyList(), "HTTP " + response.code)
                    val body = response.body ?: error("Empty response.")
                    check(!body.source().request(1_048_577L)) { "Response too large." }
                    RegistryResult(provider, registryHits(provider, JSONObject(body.string())))
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { RegistryResult(provider, emptyList(), e.javaClass.simpleName) }
        }

    suspend fun discoverTools(request: String, keywords: String = request, page: Int = 1): SearchResult = coroutineScope {
        require(request.isNotBlank() && request.length <= 6000 && page in 1..100)
        val query = keywords.trim().ifBlank { request.trim() }.take(300)
        val web = async {
            try {
                withTimeoutOrNull(38_000L) {
                    search("Find public tools, APIs, SDKs, software or libraries relevant to this request. Compare official documentation, platform compatibility, maintenance, license and cost; distinguish unknown facts. Research only: " + request.take(3000), false)
                } ?: SearchResult("", emptyList(), "Web discovery timed out.")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { SearchResult("", emptyList(), "Web discovery failed: " + e.javaClass.simpleName) }
        }
        val jobs = registries.map { provider -> async { searchRegistry(provider, query, page) } }
        val online = web.await()
        val results = jobs.map { it.await() }
        val sources = linkedMapOf<String, Source>()
        val lines = mutableListOf("Public tool discovery — registry page $page. Research only; nothing installed or executed.")
        if (online.error == null && online.sources.isNotEmpty()) {
            lines.add("Web research:\n" + online.answer.take(2200))
            online.sources.forEach { sources[it.uri] = it }
        } else lines.add("Web research unavailable: " + (online.error ?: "No sources"))
        for (result in results) {
            lines.add(result.provider + ": " + (result.error ?: (result.hits.size.toString() + " result(s)")))
            result.hits.forEach { hit ->
                lines.add("- " + hit.name + " | " + hit.detail + "\n" + hit.url)
                sources[hit.url] = Source(hit.name, hit.url)
            }
        }
        lines.add("Registry metadata is not compatibility or runtime verification. Ask for the next page or official documentation for a specific result.")
        val summary = results.joinToString("; ") { it.provider + ": " + (it.error ?: (it.hits.size.toString() + " found")) }
        SearchResult(lines.joinToString("\n"), sources.values.toList(),
            if (sources.isEmpty()) "No public sources returned." else null,
            summary, online.fallback)
    }

    private fun validSourceUrl(value: String): Boolean = runCatching {
        val uri = java.net.URI(value)
        (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
            !uri.host.isNullOrBlank() && uri.userInfo == null
    }.getOrDefault(false)

    private fun parse(json: JSONObject): SearchResult {
        val first = json.optJSONArray("candidates")?.optJSONObject(0)
            ?: return SearchResult("", emptyList(), "The search returned no answer.", "no candidates")
        val answer = GeminiRest.extractText(json)
        if (answer.isEmpty()) {
            return SearchResult(
                "", emptyList(), "The search returned no answer.",
                "empty text, finishReason=" + GeminiRest.finishReason(json)
            )
        }
        val sources = ArrayList<Source>()
        val seen = HashSet<String>()
        val chunks = first.optJSONObject("groundingMetadata")?.optJSONArray("groundingChunks")
        if (chunks != null) {
            for (i in 0 until chunks.length()) {
                val web = chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                val uri = web.optString("uri", "").trim()
                if (!validSourceUrl(uri) || !seen.add(uri)) continue
                val title = web.optString("title", "").ifBlank { uri }
                sources.add(Source(title, uri))
                if (sources.size >= 6) break
            }
        }
        if (sources.isEmpty()) return SearchResult("", emptyList(), "No grounded sources returned.", "Missing citations")
        return SearchResult(answer, sources)
    }

    // ------------------------------------------------------------------ DuckDuckGo fallback

    private suspend fun fallbackSearch(query: String, whyGeminiFailed: String): SearchResult =
        withContext(Dispatchers.IO) {
            try {
                val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36")
                    .header("Accept-Language", "en,bn;q=0.8")
                    .build()
                val html = ddgClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) "" else response.body?.string().orEmpty()
                }
                val links = Regex("class=\"result__a\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(html).toList()
                // Pair each snippet with its own result block.
                if (links.isEmpty()) {
                    return@withContext SearchResult("", emptyList(), "No results found.", whyGeminiFailed)
                }
                val sources = ArrayList<Source>()
                val sb = StringBuilder()
                for ((i, m) in links.withIndex()) {
                    if (sources.size >= 6) break
                    val title = clean(m.groupValues[2])
                    val link = decodeDdgLink(m.groupValues[1])
                    if (title.isEmpty() || !validSourceUrl(link) || sources.any { it.uri == link }) continue
                    val host = runCatching { java.net.URI(link).host }.getOrNull()?.lowercase() ?: continue
                    if (host == "duckduckgo.com" || host.endsWith(".duckduckgo.com")) continue
                    val end = links.getOrNull(i + 1)?.range?.first ?: html.length
                    val block = html.substring(m.range.last + 1, end)
                    val snippet = Regex("class=\"result__snippet\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
                        .find(block)?.groupValues?.get(1)?.let { clean(it) }.orEmpty()
                    sources.add(Source(title, link))
                    sb.append("\u2022 ").append(title)
                    if (snippet.isNotEmpty()) sb.append(" - ").append(snippet)
                    sb.append("\n\n")
                }
                if (sources.isEmpty()) {
                    SearchResult("", emptyList(), "No results found.", whyGeminiFailed)
                } else {
                    SearchResult(sb.toString().trim(), sources, null, whyGeminiFailed, fallback = true)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "DuckDuckGo fallback failed: " + e.message)
                SearchResult("", emptyList(), "Could not reach the web.", whyGeminiFailed + " | fallback: " + e.javaClass.simpleName)
            }
        }

    private fun decodeDdgLink(raw: String): String {
        var link = raw.replace("&amp;", "&")
        val marker = "uddg="
        val idx = link.indexOf(marker)
        if (idx >= 0) {
            val end = link.indexOf('&', idx)
            val enc = if (end > idx) link.substring(idx + marker.length, end) else link.substring(idx + marker.length)
            link = try { URLDecoder.decode(enc, "UTF-8") } catch (e: Exception) { enc }
        }
        if (link.startsWith("//")) link = "https:" + link
        return if (link.startsWith("http://") || link.startsWith("https://")) link else ""
    }

    private fun clean(html: String): String {
        return html.replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ").trim()
    }
}
