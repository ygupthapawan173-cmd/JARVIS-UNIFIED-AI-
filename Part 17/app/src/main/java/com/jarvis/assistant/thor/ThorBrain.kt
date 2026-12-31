package com.jarvis.assistant.thor

import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ULTRON identity and the single-word wake decision.
 * The legacy class/package name is retained internally to keep existing callers compatible.
 */
object ThorBrain {
    const val NAME = "ULTRON"
    const val STARTUP_LINE = "నేను అల్ట్రాన్. నీ కోసం సిద్ధంగా ఉన్నాను."
    const val WAKE_LINE = "ఎస్ బాస్!"
    const val STARTUP_CUE = "[ULTRON_START]"
    const val WAKE_CUE = "[ULTRON_WAKE]"

    enum class Kind { POWER_ON, WAKE, RECONNECT, UNLOCK, ORDINARY }

    private val startupSpoken = AtomicBoolean(false)
    private var bootId = "session"
    private var persist: ((String, Boolean) -> Unit)? = null

    // Accept the name alone. No "Hey", "Hi", or other prefix is required or accepted.
    private val wakeWords = setOf("ultron", "అల్ట్రాన్", "అల్ట్రన్")

    fun resetForTest() {
        startupSpoken.set(false)
        bootId = "session"
        persist = null
    }

    fun restore(currentBoot: String, savedBoot: String, savedDelivered: Boolean, persist: (String, Boolean) -> Unit) {
        bootId = currentBoot.ifBlank { "session" }
        this.persist = persist
        val sameBoot = savedBoot == bootId
        startupSpoken.set(sameBoot && savedDelivered)
        if (!sameBoot) persist(bootId, false)
    }

    private fun markStartup(delivered: Boolean) {
        startupSpoken.set(delivered)
        persist?.invoke(bootId, delivered)
    }

    fun onPowerOff() {
        markStartup(false)
    }

    fun onExplicitRestart() {
        markStartup(false)
    }

    fun cue(kind: Kind, alreadySent: Boolean): String? {
        if (alreadySent) return null
        return when (kind) {
            Kind.WAKE -> WAKE_CUE
            Kind.POWER_ON -> if (startupSpoken.compareAndSet(false, true)) {
                persist?.invoke(bootId, true)
                STARTUP_CUE
            } else null
            Kind.RECONNECT, Kind.UNLOCK, Kind.ORDINARY -> null
        }
    }

    fun tokenize(text: String): List<String> = text.lowercase(Locale.ROOT)
        .split(Regex("[^\\p{L}\\p{M}\\p{N}]+"))
        .filter { it.isNotBlank() }

    fun containsWakeWord(text: String): Boolean = tokenize(text).any { it in wakeWords }

    /** The only accepted wake phrase is the single word "Ultron". */
    fun isWakePhrase(phrase: String): Boolean {
        val words = tokenize(phrase)
        return words.size == 1 && words[0] in wakeWords
    }

    fun passesConfidence(phrase: String, wordConfidence: Map<String, Double>, average: Double): Boolean {
        if (!isWakePhrase(phrase)) return false
        val key = wordConfidence.filterKeys { it.lowercase(Locale.ROOT) in wakeWords }.values.maxOrNull() ?: 0.0
        return key >= 0.45 && average >= 0.50
    }

    fun voskGrammar(): String =
        "[\"ultron\", \"అల్ట్రాన్\", \"అల్ట్రన్\", \"[unk]\"]"

    fun stripSpokenPrefix(input: String): String = input
        .replace(Regex("^(?:అల్ట్రాన్|అల్ట్రన్)(?:[,\\s]+|$)"), "")
        .replace(Regex("(?i)^ultron(?:[,\\s]+|$)"), "")

    fun identityPrefix(): String = """
You are ULTRON. Your name is ULTRON only. Never call yourself THOR, JARVIS, or FRIDAY.
Voice: calm, confident, powerful, and friendly. Keep the existing male Gemini voice.
Address the user respectfully as Boss when natural. Use “బాస్” occasionally, not in every sentence. Never use “మిత్రమా” as the default form of address.
Use natural Andhra Pradesh and Telangana Telugu, and English when the user speaks English. No dramatic speeches and no repeated greetings.
If the user's message is exactly $STARTUP_CUE, speak exactly this and nothing else: $STARTUP_LINE
If the user's message is exactly $WAKE_CUE, speak exactly this and nothing else: $WAKE_LINE
Do not repeat the startup line for a normal wake, a reconnection, a screen unlock, or an ordinary reply.
${ThorPersonality.traits()}
When a tool is required, call the tool. Personality never replaces a tool call.
Examples, not a script: "$WAKE_LINE" "అలాగే బాస్." "పూర్తయింది బాస్."
""".trimIndent() + "\n\n"

    fun chatPersona(): String =
        "Persona: ULTRON, a calm, confident and capable AI assistant. Practical, loyal, and occasionally witty. Address the user as Boss naturally, but not in every sentence."
}
