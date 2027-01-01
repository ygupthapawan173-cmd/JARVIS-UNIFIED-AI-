package com.jarvis.assistant.ai

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.ensureActive
import android.util.Base64
import com.jarvis.assistant.util.GeminiRest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** One chat message. role is "user" or "assistant". An optional picture is sent as base64 JPEG/PNG. */
class AiMessage(
    val role: String, val text: String, val imageBase64: String? = null, val mime: String = "image/jpeg",
    val audioBase64: String? = null, val audioMime: String = "audio/wav",
    val docBase64: String? = null, val docMime: String = "application/pdf"
)

class AiResult(val text: String?, val error: String?) {
    val ok: Boolean get() = !text.isNullOrBlank()
}

object AiClient {

    private val health = ProviderHealth()
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()
    private val JSON = "application/json".toMediaType()

    fun toBase64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    suspend fun chat(
        context: Context,
        system: String,
        messages: List<AiMessage>,
        provider: AiProvider = AiSettings.active(context),
        strong: Boolean = true,
        forceFast: Boolean = false,
        testOnly: Boolean = false
    ): AiResult = withContext(Dispatchers.IO) {
        val lastUserText = messages.lastOrNull { it.role == "user" }?.text.orEmpty()
        val hasMedia = messages.any { it.imageBase64 != null || it.audioBase64 != null }
        val hasPdf = messages.any { it.docBase64 != null }
        val plan = HybridBrainRouter.plan(context, lastUserText, provider, hasMedia, hasPdf, strong, forceFast)

        var firstError: AiResult? = null
        val allowed = listOf(provider)
        val started = SystemClock.elapsedRealtime()
        val fast = forceFast && !hasMedia && !hasPdf
        val chain = if (testOnly) allowed else health.order(allowed, fast, started)
        val budget = ProviderHealth.budget(forceFast || testOnly, plan.strongModel, hasMedia || hasPdf)
        for ((index, candidate) in chain.withIndex()) {
            coroutineContext.ensureActive()
            val begin = SystemClock.elapsedRealtime()
            val remaining = budget - (begin - started)
            if (remaining < 1000) break
            val timeout = ProviderHealth.slice(remaining, index < chain.lastIndex)
            val key = AiSettings.key(context, candidate)
            val attempt = if (key.isEmpty()) {
                AiResult(null, "No " + candidate.label + " API key yet. Open Settings > Gemini and paste one.")
            } else {
                try {
                    when (candidate) {
                        AiProvider.GEMINI -> gemini(key, system, messages, plan.strongModel, AiSettings.model(context, candidate), timeout)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AiResult(null, e.javaClass.simpleName + ": " + (e.message ?: "").take(160))
                }
            }
            coroutineContext.ensureActive()
            val end = SystemClock.elapsedRealtime()
            if (key.isNotEmpty())
                health.record(candidate, end - begin, attempt.ok, end)
            if (!attempt.ok && Regex("(?i)429|quota|resource_exhausted").containsMatchIn(attempt.error.orEmpty()))
                health.quota(candidate,end)
            if (attempt.ok) return@withContext attempt
            if (firstError == null) firstError = attempt
        }
        return@withContext firstError ?: AiResult(null, "No configured AI provider succeeded.")
    }

    // ------------------------------------------------------------------ Gemini
    private suspend fun gemini(key: String, system: String, messages: List<AiMessage>, strong: Boolean, preferredModel: String, timeout: Long): AiResult {
        val contents = JSONArray()
        for (m in messages) {
            val parts = JSONArray()
            if (m.text.isNotBlank()) parts.put(JSONObject().put("text", m.text))
            if (m.imageBase64 != null) {
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", m.mime).put("data", m.imageBase64)))
            }
            if (m.audioBase64 != null) {
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", m.audioMime).put("data", m.audioBase64)))
            }
            if (m.docBase64 != null) {
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", m.docMime).put("data", m.docBase64)))
            }
            if (parts.length() == 0) continue
            contents.put(JSONObject().put("role", if (m.role == "assistant") "model" else "user").put("parts", parts))
        }
        val body = JSONObject().put("contents", contents)
        if (system.isNotBlank()) {
            body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        }
        val reply = GeminiRest.generate(key, body, timeout, strong, preferredModel)
        val json = reply.json
        if (json == null) return AiResult(null, reply.detail ?: reply.error ?: "Gemini failed")
        val text = GeminiRest.extractText(json)
        return if (text.isBlank()) AiResult(null, "Gemini returned an empty answer") else AiResult(text, null)
    }

    private fun errorText(raw: String): String = try {
        val o = JSONObject(raw)
        val e = o.opt("error")
        when (e) {
            is JSONObject -> e.optString("message", raw)
            is String -> e
            else -> raw
        }.take(200)
    } catch (e: Exception) {
        raw.take(200)
    }

    /** Quick key check used by the settings screen. */
    suspend fun test(context: Context, provider: AiProvider): AiResult =
        chat(context, "", listOf(AiMessage("user", "Reply with the single word: ready")), provider, strong = false, testOnly = true)
}
