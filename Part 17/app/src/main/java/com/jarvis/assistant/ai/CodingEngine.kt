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
        Provider("nvidia", "NVIDIA NIM", "https://integrate.api.nvidia.com/v1/chat/completions", "qwen/qwen3-coder-480b-a35b-instruct")
    )
    private val mutex = Mutex()
    private val cooldown = mutableMapOf<String, Long>()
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
                    return AiResult(null, provider.label + ": HTTP " + response.code)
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

    suspend fun generate(context: Context, system: String, prompt: String): AiResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val p = try { prefs(context) } catch (_: Exception) {
                return@withLock AiResult(null, "Encrypted coding key storage unavailable")
            }
            val errors = ArrayList<String>()
            for (provider in providers) {
                val key = p.getString(provider.id, "").orEmpty()
                if (key.isBlank()) continue
                if ((cooldown[provider.id] ?: 0L) > SystemClock.elapsedRealtime()) {
                    errors.add(provider.label + ": quota cooldown")
                    continue
                }
                val result = call(provider, key, system, prompt, false)
                if (result.ok) return@withLock result
                errors.add(result.error.orEmpty())
            }
            AiResult(null, errors.joinToString(" | ").ifBlank { "Configure Kilo or NVIDIA coding keys first." })
        }
    }

    suspend fun test(context: Context): String = withContext(Dispatchers.IO) {
        mutex.withLock {
            val p = try { prefs(context) } catch (_: Exception) { return@withLock "Encrypted key storage unavailable." }
            providers.joinToString(" | ") { provider ->
                val key = p.getString(provider.id, "").orEmpty()
                if (key.isBlank()) provider.label + ": not configured"
                else if ((cooldown[provider.id] ?: 0L) > SystemClock.elapsedRealtime()) provider.label + ": quota cooldown"
                else {
                    val r = call(provider, key, "Reply with the single word ready.", "Connection test", true)
                    if (r.ok) provider.label + ": responded" else r.error.orEmpty()
                }
            }
        }
    }
}
