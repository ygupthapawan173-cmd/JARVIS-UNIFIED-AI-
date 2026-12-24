package com.jarvis.assistant.util

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import java.security.MessageDigest
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/** Task-aware Gemini REST routing; free-tier-capable IDs, per-key discovery, bounded fallback. */
object GeminiRest {

    private const val TAG = "GeminiRest"
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta/"

    class Reply(val json: JSONObject?, val error: String?, val detail: String?, val model: String?)

    private class Outcome(val kind: Int, val json: JSONObject?, val message: String, val cooldownMs: Long = 0L)

    private const val OK = 0
    private const val RETRY = 1
    private const val KEY_PROBLEM = 2
    private const val BLOCKED = 3

    // Free-tier-capable IDs, not a statement of the account's billing or available quota.
    private val FAST_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.8-flash", "gemini-2.5-flash-lite")
    private val STRONG_MODELS = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-2.5-flash-lite")
    private val SEARCH_MODELS = listOf("gemini-2.5-flash-lite")

    /** Honor an explicitly selected, eligible model without expanding the existing allowlist. */
    internal fun modelQueue(available: List<String>?, strong: Boolean, search: Boolean, preferredModel: String? = null): List<String> {
        val order = if (search) SEARCH_MODELS else if (strong) STRONG_MODELS else FAST_MODELS
        val eligible = if (available == null) order else order.filter { it in available }
        val preferred = preferredModel?.trim()?.removePrefix("models/")
        return if (preferred != null && preferred in eligible) {
            listOf(preferred) + eligible.filterNot { it == preferred }
        } else eligible
    }

    private class RoutingState {
        @Volatile var available: List<String>? = null
        @Volatile var refreshedAt: Long = -1L
        val cooldown = ConcurrentHashMap<String, Long>()
    }
    // Preserve discovery and backoff through A -> B -> A key changes without retaining secrets.
    internal class SlotCache<T : Any> {
        private val entries = LinkedHashMap<String, T>(2, 0.75f, true)

        @Synchronized fun get(fingerprint: String, create: () -> T): T {
            entries[fingerprint]?.let { return it }
            val value = create()
            if (entries.size >= 2) entries.remove(entries.keys.first())
            entries[fingerprint] = value
            return value
        }
    }
    private val states = SlotCache<RoutingState>()

    @Synchronized private fun stateFor(apiKey: String): RoutingState {
        val hash = MessageDigest.getInstance("SHA-256").digest(apiKey.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return states.get(hash) { RoutingState() }
    }

    private fun isGrounded(body: JSONObject): Boolean {
        val tools = body.optJSONArray("tools") ?: return false
        return (0 until tools.length()).any { i ->
            tools.optJSONObject(i)?.let { it.has("google_search") || it.has("googleSearch") } == true
        }
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun generate(apiKeyRaw: String, body: JSONObject, budgetMs: Long, strong: Boolean, preferredModel: String? = null): Reply =
        withContext(Dispatchers.IO) {
            val apiKey = apiKeyRaw.trim()
            if (apiKey.isEmpty()) {
                return@withContext Reply(null, "NO_KEY", "No Gemini API key is saved in Settings.", null)
            }
            val deadline = SystemClock.elapsedRealtime() + budgetMs
            val payload: RequestBody = body.toString().toRequestBody("application/json".toMediaType())
            val notes = ArrayList<String>()

            val routing = stateFor(apiKey)
            val search = isGrounded(body)
            val now = SystemClock.elapsedRealtime()
            if (routing.refreshedAt < 0L || now - routing.refreshedAt >= 300_000L) {
                synchronized(routing) {
                    val current = SystemClock.elapsedRealtime()
                    val remaining = deadline - current
                    if (remaining >= 4000L && (routing.refreshedAt < 0L || current - routing.refreshedAt >= 300_000L)) {
                        val found = discoverModels(apiKey, minOf(6_000L, remaining - 3_000L))
                        if (found != null) routing.available = found
                        routing.refreshedAt = SystemClock.elapsedRealtime()
                    }
                }
            }
            val models = modelQueue(routing.available, strong, search, preferredModel)
            if (models.isEmpty()) notes.add("No eligible discovered model for this task")
            for (model in models) {
                coroutineContext.ensureActive()
                if ((routing.cooldown[model] ?: 0L) > SystemClock.elapsedRealtime()) {
                    notes.add(model + " -> cooldown")
                    continue
                }
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining < 3000L) {
                    notes.add("out of time before trying " + model)
                    break
                }
                val attemptMs = minOf(remaining, if (strong) 32_000L else 15_000L)
                val outcome = callOnce(model, apiKey, payload, attemptMs)
                val transient = outcome.kind == RETRY && outcome.message.startsWith("HTTP 50")
                val recovered = if (transient && deadline - SystemClock.elapsedRealtime() > 4_000L) {
                    callOnce(model, apiKey, payload, minOf(deadline - SystemClock.elapsedRealtime(), 8_000L))
                } else outcome
                coroutineContext.ensureActive()
                if (recovered.kind == OK) return@withContext Reply(recovered.json, null, null, model)
                if (recovered.kind == KEY_PROBLEM) return@withContext Reply(null, "KEY", recovered.message, model)
                if (recovered.kind == BLOCKED) return@withContext Reply(null, "BLOCKED", recovered.message, model)
                if (recovered.cooldownMs > 0L) {
                    val until = SystemClock.elapsedRealtime() + recovered.cooldownMs
                    routing.cooldown.merge(model, until) { a, b -> maxOf(a, b) }
                }
                notes.add(model + " -> " + recovered.message)
            }
            Reply(null, "FAILED", notes.joinToString("; ").take(600), null)
        }

    internal fun retryDelayMs(code: Int, header: String?, body: String, nowMs: Long = System.currentTimeMillis()): Long {
        val minimum = when (code) {
            429 -> 60_000L
            502, 503, 504 -> 30_000L
            else -> return 0L
        }
        var delay = maxOf(minimum, RetryAfterDelay.millis(header, nowMs))
        val details = runCatching { JSONObject(body).optJSONObject("error")?.optJSONArray("details") }.getOrNull()
            ?: return delay
        for (i in 0 until details.length()) {
            val item = details.optJSONObject(i) ?: continue
            if (item.optString("@type") != "type.googleapis.com/google.rpc.RetryInfo") continue
            val duration = item.optString("retryDelay")
            if (!duration.endsWith('s')) continue
            val value = duration.dropLast(1).toDoubleOrNull() ?: continue
            if (value.isFinite() && value > 0) delay = maxOf(delay, kotlin.math.ceil(value * 1000).toLong())
        }
        return delay.coerceAtMost(86_400_000L)
    }

    private fun callOnce(model: String, apiKey: String, payload: RequestBody, timeoutMs: Long): Outcome {
        val request = Request.Builder()
            .url(BASE + "models/" + model + ":generateContent")
            .header("x-goog-api-key", apiKey)
            .post(payload)
            .build()
        val callClient = client.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        return try {
            callClient.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    try {
                        val json = JSONObject(text)
                        val reason = finishReason(json)
                        val blocked = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                        if ((blocked.isNotBlank() && blocked != "BLOCK_REASON_UNSPECIFIED") || reason in setOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII")) {
                            Outcome(BLOCKED, null, "Request blocked by provider policy")
                        } else if (extractText(json).isBlank()) {
                            Outcome(RETRY, null, "empty model answer", 15_000L)
                        } else Outcome(OK, json, "")
                    } catch (e: Exception) {
                        Outcome(RETRY, null, "unreadable response")
                    }
                } else {
                    val msg = errorMessage(text)
                    Log.w(TAG, model + " HTTP " + response.code)
                    when (response.code) {
                        429, 502, 503, 504 -> {
                            val reason = if (response.code == 429) "quota limited" else "provider unavailable"
                            Outcome(RETRY, null, "HTTP " + response.code + ": " + reason,
                                retryDelayMs(response.code, response.header("Retry-After"), text))
                        }
                        404, 410 -> Outcome(RETRY, null, "HTTP " + response.code + ": model unavailable", 300_000L)
                        401, 403 -> Outcome(KEY_PROBLEM, null, "HTTP " + response.code + ": key or project denied")
                        400 -> if (msg.contains("API key", ignoreCase = true)) {
                            Outcome(KEY_PROBLEM, null, "HTTP 400: key rejected")
                        } else {
                            Outcome(RETRY, null, "HTTP 400: request rejected")
                        }
                        else -> Outcome(RETRY, null, "HTTP " + response.code)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, model + " failed: " + e.javaClass.simpleName)
            Outcome(RETRY, null, e.javaClass.simpleName)
        }
    }

    private fun errorMessage(raw: String): String {
        return try {
            JSONObject(raw).optJSONObject("error")?.optString("message", "").orEmpty().ifBlank { raw.take(160) }.take(180)
        } catch (e: Exception) {
            raw.take(160)
        }
    }

    private fun discoverModels(apiKey: String, timeoutMs: Long): List<String>? {
        return try {
            val request = Request.Builder()
                .url(BASE + "models?pageSize=200")
                .header("x-goog-api-key", apiKey)
                .build()
            client.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build().newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val responseText = response.body?.string().orEmpty()
                val models = JSONObject(responseText).optJSONArray("models")
                    ?: return null
                val names = ArrayList<String>()
                for (i in 0 until models.length()) {
                    val o = models.getJSONObject(i)
                    val name = o.optString("name", "").removePrefix("models/")
                    val methods = o.optJSONArray("supportedGenerationMethods")
                    var canGenerate = false
                    if (methods != null) {
                        for (j in 0 until methods.length()) {
                            if (methods.optString(j) == "generateContent") canGenerate = true
                        }
                    }
                    if (canGenerate && name in (FAST_MODELS + SEARCH_MODELS)) names.add(name)
                }
                // Do not treat a truncated model catalog as an authoritative complete list.
                if (JSONObject(responseText).optString("nextPageToken").isNotBlank()) null else names.distinct()
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Joins every normal text part of the first candidate (thinking parts are skipped). */
    fun extractText(json: JSONObject): String {
        val first = json.optJSONArray("candidates")?.optJSONObject(0) ?: return ""
        val parts = first.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val t = part.optString("text", "")
            if (t.isNotBlank()) sb.append(t)
        }
        return sb.toString().trim()
    }

    fun finishReason(json: JSONObject): String =
        json.optJSONArray("candidates")?.optJSONObject(0)?.optString("finishReason", "").orEmpty()
}
