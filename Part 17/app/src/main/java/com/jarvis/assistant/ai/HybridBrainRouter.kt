package com.jarvis.assistant.ai

import android.content.Context
import com.jarvis.assistant.pro.OfflineAssistant
import java.util.Locale

/**
 * Hybrid Cloud & On-Device Brain Smart Router (Wave 2):
 * Evaluates prompt complexity, connectivity, and configured provider keys so ULTRON:
 *   - uses light/fast local tier for simple utility prompts when local/custom model is enabled
 *   - scales up to strong cloud reasoning models for coding, research, vision, and PDFs
 *   - builds an ordered failover provider chain (Primary -> backup cloud keys -> local Custom/Ollama -> OfflineAssistant)
 */
object HybridBrainRouter {

    enum class Complexity { SIMPLE, BALANCED, DEEP_REASONING }

    data class RoutePlan(
        val complexity: Complexity,
        val orderedProviders: List<AiProvider>,
        val strongModel: Boolean
    )

    private val COMPLEX_RE = Regex(
        "(?i)\\b(research|analy[sz]e|architect|compare|debug|refactor|algorithm|proof|derive|plan|strategy|code|sql|kotlin|python|json|summarize|explain in depth|విశ్లేషణ|పరిశోధన|వివరించు|కోడ్)\\b"
    )

    private val SIMPLE_RE = Regex(
        "(?i)^\\s*(hi|hello|hey|thanks|thank you|ok|time|date|battery|good morning|good night|నమస్తే|ధన్యవాదాలు)\\b"
    )

    internal fun classifyComplexity(prompt: String, hasMedia: Boolean): Complexity {
        if (hasMedia || prompt.length > 220 || COMPLEX_RE.containsMatchIn(prompt)) {
            return Complexity.DEEP_REASONING
        }
        if (prompt.length <= 45 && SIMPLE_RE.containsMatchIn(prompt)) {
            return Complexity.SIMPLE
        }
        return Complexity.BALANCED
    }

    internal fun buildProviderChain(
        primary: AiProvider,
        readyProviders: List<AiProvider>,
        complexity: Complexity,
        preferLocalForSimple: Boolean,
        forceFast: Boolean = false
    ): List<AiProvider> {
        val out = LinkedHashSet<AiProvider>()
        if (preferLocalForSimple && (complexity == Complexity.SIMPLE || forceFast) && AiProvider.CUSTOM in readyProviders) {
            out += AiProvider.CUSTOM
        }
        if (forceFast && AiProvider.GROQ in readyProviders) {
            out += AiProvider.GROQ
        }
        out += primary
        val fastOrder = listOf(
            AiProvider.GROQ, AiProvider.GEMINI, AiProvider.OPENAI, AiProvider.DEEPSEEK,
            AiProvider.OPENROUTER, AiProvider.MISTRAL, AiProvider.PERPLEXITY, AiProvider.ANTHROPIC
        )
        for (p in fastOrder) {
            if (p in readyProviders) out += p
        }
        if (AiProvider.CUSTOM in readyProviders) out += AiProvider.CUSTOM
        return out.toList()
    }

    fun plan(
        context: Context,
        prompt: String,
        primary: AiProvider,
        hasMedia: Boolean,
        hasPdf: Boolean,
        strongRequested: Boolean,
        forceFast: Boolean = false
    ): RoutePlan {
        val complexity = if (forceFast && !hasMedia && !hasPdf) Complexity.SIMPLE else classifyComplexity(prompt, hasMedia || hasPdf)
        val ready = AiProvider.values().filter { p ->
            if (p == AiProvider.CUSTOM) {
                AiSettings.baseUrl(context, p).isNotBlank() && AiSettings.model(context, p).isNotBlank()
            } else {
                AiSettings.key(context, p).isNotBlank()
            }
        }
        val preferLocalSimple = AiSettings.localFallbackEnabled(context) &&
            !hasPdf && !hasMedia &&
            AiSettings.baseUrl(context, AiProvider.CUSTOM).isNotBlank() &&
            !OfflineAssistant.isOnline(context)
        val rawChain = buildProviderChain(primary, ready, complexity, preferLocalSimple, forceFast && !hasMedia && !hasPdf)
        val filteredChain = if (hasPdf) rawChain.filter { it == AiProvider.GEMINI || it == AiProvider.ANTHROPIC }.ifEmpty { listOf(primary) } else rawChain
        return RoutePlan(
            complexity = complexity,
            orderedProviders = filteredChain.ifEmpty { listOf(primary) },
            strongModel = (hasPdf || hasMedia || !forceFast) && (strongRequested || complexity == Complexity.DEEP_REASONING)
        )
    }
}
