package com.jarvis.assistant.pro

import android.content.Context
import com.jarvis.assistant.data.model.GeminiConstants
import com.jarvis.assistant.data.preferences.AppPreferences

/** Persona-scoped access for first-party QUANT OMEGA X. Not a subscription or server auth. */
object QuantProAccess {
    const val PLUGIN_ID = "jarvis_quant_omega_x"
    const val REQUIRED_MESSAGE = "QUANT OMEGA X is available only in Jarvis Pro mode."

    internal fun allowsPlugin(personality: String, id: String): Boolean =
        id != PLUGIN_ID || personality == GeminiConstants.PERSONALITY_ASSISTANT

    internal fun allowsTool(personality: String, name: String): Boolean =
        !name.removePrefix("plugin_").startsWith("qox_") ||
            personality == GeminiConstants.PERSONALITY_ASSISTANT

    fun allowsPlugin(context: Context, id: String): Boolean =
        allowsPlugin(AppPreferences(context).personality, id)

    fun allowsTool(context: Context, name: String): Boolean =
        allowsTool(AppPreferences(context).personality, name) &&
            (!name.removePrefix("plugin_").startsWith("qox_") || JvaPlugins.isEnabled(context, PLUGIN_ID))
}
