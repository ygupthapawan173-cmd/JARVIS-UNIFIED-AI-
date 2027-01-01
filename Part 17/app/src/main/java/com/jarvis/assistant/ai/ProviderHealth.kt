package com.jarvis.assistant.ai

/** Keep the Gemini request budget independent of model selection. */
internal object ProviderHealth {
    fun budget(fast: Boolean, strong: Boolean, media: Boolean): Long = when {
        fast && media -> 18000L
        fast -> 12000L
        strong || media -> 65000L
        else -> 30000L
    }
}
