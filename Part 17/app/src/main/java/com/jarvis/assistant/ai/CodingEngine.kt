package com.jarvis.assistant.ai

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Separate opt-in coding credentials; no Gemini or paid Kilo route. */
internal object CodingEngine {
    private data class Provider(val id: String, val label: String, val url: String, val model: String)
    private val providers = listOf(
        Provider("kilo", "Kilo Auto Free", "https://ai-gateway.kilo.ai/api/v1/chat/completions", "kilo-auto/free"),
        Provider("nvidia", "NVIDIA NIM", "https://integrate.api.nvidia.com/v1/chat/completions", "qwen/qwen3.5-122b-a10b")
    )
    // Keep quota/catalog state safe while different providers work concurrently.
    private val providerLocks = providers.associate { it.id to Mutex() }
    private val cooldown = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val nvidiaModels = listOf("qwen/qwen3.5-122b-a10b", "openai/gpt-oss-120b", "meta/llama-3.3-70b-instruct")
    private var catalogKey = ""
    private var catalogAt = -1L
    private var catalog: List<String>? = null

    internal fun eligibleNvidia(available: List<String>?): List<String> =
        if (available == null) nvidiaModels else nvidiaModels.filter { it in available }

    internal fun <T> firstSuccess(candidates: List<T>, tryOne: (T) -> AiResult): AiResult {
        val errors = ArrayList<String>()
        for (candidate in candidates) {
            val result = tryOne(candidate)
            if (result.ok && !result.text.isNullOrBlank()) return result
            errors.add(result.error?.takeIf { it.isNotBlank() } ?: "Empty coding response")
        }
        return AiResult(null, errors.joinToString(" | ").ifBlank { "No eligible coding model." })
    }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(95, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    @Volatile private var cached: SharedPreferences? = null

    @Synchronized
    private fun prefs(context: Context): SharedPreferences {
        cached?.let { return it }
        val app = context.applicationContext
        val master = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(app, "jarvis_coding_secrets", master,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM).also { cached = it }
    }

    fun configuredProviderCount(context: Context): Int = try {
        val p = prefs(context)
        providers.count { !p.getString(it.id, "").isNullOrBlank() }
    } catch (_: Exception) { 0 }

    fun hasConfigured(context: Context): Boolean = try {
        val p = prefs(context)
        providers.any { !p.getString(it.id, "").isNullOrBlank() }
    } catch (_: Exception) { false }

    fun summary(context: Context): String = try {
        val p = prefs(context)
        providers.joinToString(" | ") { it.label + if (p.getString(it.id, "").isNullOrBlank()) ": not configured" else ": key saved" }
    } catch (_: Exception) { "Encrypted key storage unavailable." }

    fun save(context: Context, kilo: String, nvidia: String): String? = try {
        val edit = prefs(context).edit()
        for ((id, raw) in listOf("kilo" to kilo, "nvidia" to nvidia)) {
            val key = raw.trim()
            require(key.length <= 4096 && key.none { it.isWhitespace() }) { "Invalid key format" }
            if (key.isNotEmpty()) edit.putString(id, key)
        }
        if (edit.commit()) null else "Could not save coding keys."
    } catch (_: Exception) { "Could not save keys. Check format and Android Keystore." }

    fun clear(context: Context): String? = try {
        if (prefs(context).edit().clear().commit()) null else "Could not clear keys."
    } catch (_: Exception) { "Encrypted key storage unavailable." }

    private fun discoverNvidia(key: String): List<String> {
        val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
        val now = SystemClock.elapsedRealtime()
        if (catalogKey != fingerprint) {
            catalogKey = fingerprint
            catalogAt = -1L
            catalog = null
            cooldown.keys.filter { it == "nvidia" || it.startsWith("nvidia:") }.toList().forEach { cooldown.remove(it) }
        }
        if (catalogAt < 0L || now - catalogAt >= 300_000L) {
            val found: List<String>? = try {
                val request = Request.Builder().url("https://integrate.api.nvidia.com/v1/models")
                    .header("Authorization", "Bearer $key").build()
                client.newBuilder().callTimeout(6, TimeUnit.SECONDS).build().newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val data = JSONObject(response.body?.string().orEmpty()).optJSONArray("data") ?: return@use null
                    (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id") }
                }
            } catch (_: Exception) { null }
            if (found != null) catalog = found
            catalogAt = now
        }
        return eligibleNvidia(catalog)
    }

    private fun callWithFallback(provider: Provider, key: String, system: String, prompt: String, test: Boolean): AiResult {
        if (provider.id != "nvidia") {
            if ((cooldown[provider.id + ":" + provider.model] ?: 0L) > SystemClock.elapsedRealtime()) {
                return AiResult(null, provider.label + ": model unavailable / cooldown")
            }
            return call(provider, key, system, prompt, test)
        }
        return firstSuccess(discoverNvidia(key)) { model ->
            val candidate = provider.copy(model = model)
            if ((cooldown["nvidia"] ?: 0L) > SystemClock.elapsedRealtime() || (cooldown["nvidia:$model"] ?: 0L) > SystemClock.elapsedRealtime()) AiResult(null, "$model unavailable / cooldown")
            else call(candidate, key, system, prompt, test)
        }
    }

    private fun call(provider: Provider, key: String, system: String, prompt: String, test: Boolean): AiResult {
        val body = JSONObject().put("model", provider.model)
            .put("stream", false).put("max_tokens", if (test) 32 else 8192)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", prompt)))
        val request = Request.Builder().url(provider.url)
            .header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    if (response.code == 429) {
                        val seconds = response.header("Retry-After")?.toLongOrNull()?.coerceIn(60L, 3600L) ?: 60L
                        cooldown[provider.id] = SystemClock.elapsedRealtime() + seconds * 1000L
                    }
                    if (response.code == 404 || response.code == 410) {
                        cooldown[provider.id + ":" + provider.model] = SystemClock.elapsedRealtime() + 300_000L
                        if (provider.id == "nvidia") catalogAt = -1L
                    }
                    if (response.code == 401 || response.code == 403) cooldown[provider.id] = SystemClock.elapsedRealtime() + 60_000L
                    return AiResult(null, provider.label + " [" + provider.model + "]: HTTP " + response.code)
                }
                val raw = response.body?.string().orEmpty()
                val choice = JSONObject(raw).optJSONArray("choices")?.optJSONObject(0)
                if (choice?.optString("finish_reason") == "length") return AiResult(null, provider.label + ": output truncated")
                val text = choice?.optJSONObject("message")?.optString("content").orEmpty().trim()
                if (text.isBlank()) AiResult(null, provider.label + ": empty response") else AiResult(text, null)
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { AiResult(null, provider.label + ": connection or response failed") }
    }

    internal fun preferredProviderIds(configured: List<String>, preferNvidia: Boolean): List<String> =
        if (preferNvidia) configured.sortedBy { if (it == "nvidia") 0 else 1 } else configured

    suspend fun generate(context: Context, system: String, prompt: String, preferNvidia: Boolean = false): AiResult = withContext(Dispatchers.IO) {
        val p = try { prefs(context) } catch (_: Exception) {
            return@withContext AiResult(null, "Encrypted coding key storage unavailable")
        }
        val configured = preferredProviderIds(providers.filter { !p.getString(it.id, "").isNullOrBlank() }.map { it.id }, preferNvidia)
        if (configured.isEmpty()) return@withContext AiResult(null, "Configure Kilo or NVIDIA coding keys first.")
        val errors = ArrayList<String>()
        for (id in configured) {
            val provider = providers.first { it.id == id }
            val result = providerLocks.getValue(id).withLock {
                val key = p.getString(id, "").orEmpty()
                if (key.isBlank()) AiResult(null, provider.label + ": not configured")
                else if ((cooldown[id] ?: 0L) > SystemClock.elapsedRealtime()) AiResult(null, provider.label + ": quota cooldown")
                else callWithFallback(provider, key, system, prompt, false)
            }
            if (result.ok && !result.text.isNullOrBlank()) return@withContext result
            errors.add(result.error?.takeIf { it.isNotBlank() } ?: "Empty coding response")
        }
        AiResult(null, errors.joinToString(" | ").ifBlank { "No eligible coding model." })
    }

    suspend fun test(context: Context): String = withContext(Dispatchers.IO) {
        val p = try { prefs(context) } catch (_: Exception) { return@withContext "Encrypted key storage unavailable." }
        val results = ArrayList<String>()
        for (provider in providers) {
            results.add(providerLocks.getValue(provider.id).withLock {
                val key = p.getString(provider.id, "").orEmpty()
                if (key.isBlank()) provider.label + ": not configured"
                else if ((cooldown[provider.id] ?: 0L) > SystemClock.elapsedRealtime()) provider.label + ": quota cooldown"
                else {
                    val r = callWithFallback(provider, key, "Reply with the single word ready.", "Connection test", true)
                    if (r.ok) provider.label + ": responded" else r.error.orEmpty()
                }
            })
        }
        results.joinToString(" | ")
    }
}
