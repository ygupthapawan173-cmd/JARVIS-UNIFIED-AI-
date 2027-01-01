package com.jarvis.assistant.ai

import android.content.Context
import android.util.Base64
import com.jarvis.assistant.util.GeminiRest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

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

    fun toBase64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    suspend fun chat(
        context: Context,
        system: String,
        messages: List<AiMessage>,
        provider: AiProvider = AiSettings.active(context),
        strong: Boolean = true,
        forceFast: Boolean = false
    ): AiResult = withContext(Dispatchers.IO) {
        val lastUserText = messages.lastOrNull { it.role == "user" }?.text.orEmpty()
        val hasMedia = messages.any { it.imageBase64 != null || it.audioBase64 != null }
        val hasPdf = messages.any { it.docBase64 != null }
        val plan = HybridBrainRouter.plan(lastUserText, hasMedia, hasPdf, strong, forceFast)
        val timeout = ProviderHealth.budget(forceFast, plan.strongModel, hasMedia || hasPdf)
        request(context, provider, AiSettings.key(context, provider), system, messages, plan.strongModel, timeout)
    }

    private suspend fun request(
        context: Context, provider: AiProvider, key: String, system: String,
        messages: List<AiMessage>, strong: Boolean, timeout: Long
    ): AiResult {
        if (key.isBlank()) return AiResult(null, "Add a Gemini API key in Settings.")
        return try {
            gemini(key, system, messages, strong, AiSettings.model(context, provider), timeout)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AiResult(null, e.javaClass.simpleName + ": " + (e.message ?: "").take(160))
        }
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

    /** Validate the candidate without replacing the installed key. */
    suspend fun test(context: Context, candidateKey: String): AiResult = withContext(Dispatchers.IO) {
        request(context, AiProvider.GEMINI, candidateKey, "",
            listOf(AiMessage("user", "Reply with the single word: ready")),
            false, ProviderHealth.budget(true, false, false))
    }
}
