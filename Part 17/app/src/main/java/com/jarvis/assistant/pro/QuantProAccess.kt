package com.jarvis.assistant.pro

import android.content.Context

/** Deny retired packages on upgraded phones, including old local imports. */
internal object QuantProAccess {
    const val PLUGIN_ID = "jarvis_quant_omega_x"
    const val REQUIRED_MESSAGE = RetiredPlugins.MESSAGE
    fun allowsPlugin(context: Context, id: String) = !RetiredPlugins.isRetired(id)
    fun allowsTool(context: Context, name: String) =
        !name.lowercase().removePrefix("plugin_").startsWith("qox_")
}
