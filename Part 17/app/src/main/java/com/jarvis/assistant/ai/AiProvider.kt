package com.jarvis.assistant.ai

import android.content.Context
enum class AiProvider(
    val id: String,
    val label: String,
    val defaultModel: String,
    
    val keyHint: String
) {
    GEMINI("gemini", "Google Gemini", "gemini-flash-latest", "AIza...");

    companion object {
        fun fromId(id: String?): AiProvider = values().firstOrNull { it.id == id } ?: GEMINI
    }
}

/** Saved provider settings (one key / model / base URL per provider, plus the active one). */
object AiSettings {
    private const val PREFS = "jarvis_ai_providers"

    private fun p(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun active(context: Context): AiProvider = AiProvider.fromId(p(context).getString("active", null))

    fun setActive(context: Context, provider: AiProvider) {
        p(context).edit().putString("active", provider.id).apply()
    }

    fun key(context: Context, provider: AiProvider): String {
        // Part 15: keys are stored encrypted. Keys saved by older versions are moved over once.
        var own = SecureStore.get(context, "key_" + provider.id).trim()
        if (own.isEmpty()) {
            val old = p(context).getString("key_" + provider.id, "")?.trim().orEmpty()
            if (old.isNotEmpty()) {
                // Do not delete the legacy value unless encrypted persistence succeeded.
                if (SecureStore.put(context, "key_" + provider.id, old)) {
                    p(context).edit().remove("key_" + provider.id).apply()
                    own = old
                } else {
                    return ""
                }
            }
        }
        if (own.isNotEmpty() || provider != AiProvider.GEMINI) return own
        // The Gemini key that older versions saved in Settings still works.
        return try {
            com.jarvis.assistant.JarvisApp.instance.preferences.apiKey
        } catch (e: Exception) {
            ""
        }
    }

    fun setKey(context: Context, provider: AiProvider, key: String) {
        SecureStore.put(context, "key_" + provider.id, key.trim())
        if (provider == AiProvider.GEMINI) {
            try { com.jarvis.assistant.JarvisApp.instance.preferences.apiKey = key.trim() } catch (e: Exception) {}
        }
    }

    fun model(context: Context, provider: AiProvider): String =
        p(context).getString("model_" + provider.id, "")?.trim().orEmpty().ifEmpty { provider.defaultModel }

    fun setModel(context: Context, provider: AiProvider, model: String) {
        p(context).edit().putString("model_" + provider.id, model.trim()).apply()
    }

    fun economyEnabled(context: Context): Boolean = p(context).getBoolean("short_chat_context", false)
    fun setEconomyEnabled(context: Context, enabled: Boolean) {
        p(context).edit().putBoolean("short_chat_context", enabled).apply()
    }

    /** True when the active provider has everything it needs. */
    fun isReady(context: Context): Boolean {
        return key(context, active(context)).isNotEmpty()
    }
}
