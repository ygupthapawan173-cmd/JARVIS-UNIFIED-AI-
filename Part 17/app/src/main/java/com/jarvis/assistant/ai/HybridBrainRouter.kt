package com.jarvis.assistant.ai

import android.content.Context
import java.util.Locale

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
        return RoutePlan(
            complexity = complexity,
            orderedProviders = listOf(primary),
            strongModel = (hasPdf || hasMedia || !forceFast) && (strongRequested || complexity == Complexity.DEEP_REASONING)
        )
    }
}
