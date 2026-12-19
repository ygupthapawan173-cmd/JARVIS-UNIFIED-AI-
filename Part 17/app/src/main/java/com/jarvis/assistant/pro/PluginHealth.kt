package com.jarvis.assistant.pro

/** Read-only registration status; never treats registration as proof that a tool executed successfully. */
internal object PluginHealth {
    data class Report(val enabled: Boolean, val allowed: Boolean, val toolCount: Int, val registeredCount: Int) {
        val missingCount: Int get() = toolCount - registeredCount
        val activationLabel: String get() = when {
            !allowed -> "Unavailable"
            !enabled -> "Disabled"
            missingCount > 0 -> "Enabled · registration incomplete"
            else -> "Enabled"
        }
    }

    fun inspect(declaredTools: Collection<String>, registered: Set<String>, enabled: Boolean, allowed: Boolean): Report {
        val names = declaredTools.toSet()
        return Report(enabled && allowed, allowed, names.size, names.count { it in registered })
    }
}
