package com.jarvis.assistant.thor

import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * THOR identity, wake-word decision, and the one-time startup line.
 * Internal preference id "Jarvis Pro" stays unchanged so saved settings and tools still match.
 */
object ThorBrain {
    const val NAME = "THOR"
    const val STARTUP_LINE = "ఓడిన్ కుమారుడిని నేను. నీ కోసం వేచి ఉన్నాను."
    const val WAKE_LINE = "చెప్పు మిత్రమా."
    const val STARTUP_CUE = "[THOR_START]"
    const val WAKE_CUE = "[THOR_WAKE]"

    enum class Kind { POWER_ON, WAKE, RECONNECT, UNLOCK, ORDINARY }

    private val startupSpoken = AtomicBoolean(false)
    private var bootId = "session"
    private var persist: ((String, Boolean) -> Unit)? = null
    private val wakeWords = setOf("thor", "థోర్")
    private val fillers = setOf("hey", "hi", "hello", "ok", "okay", "హే")

    fun resetForTest() {
        startupSpoken.set(false)
        bootId = "session"
        persist = null
    }

    /**
     * Survives process death. A new boot may speak once. The same boot does not
     * speak again after activity recreation, a killed process, or a reconnect.
     */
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

    /** User explicitly restarted the assistant. The Odin line is allowed once more. */
    fun onExplicitRestart() {
        markStartup(false)
    }

    /**
     * What Gemini should be asked to say, or null when this activation must stay silent.
     * Wake never consumes the startup line. Reconnect, unlock, and ordinary turns say nothing.
     */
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

    /** Hey is allowed but never required. Jarvis is not a wake word. */
    fun isWakePhrase(phrase: String): Boolean {
        val words = tokenize(phrase)
        if (words.isEmpty() || words.none { it in wakeWords }) return false
        return words.all { it in wakeWords || it in fillers }
    }

    fun passesConfidence(phrase: String, wordConfidence: Map<String, Double>, average: Double): Boolean {
        if (!isWakePhrase(phrase)) return false
        val key = wakeWords.maxOf { wordConfidence[it] ?: 0.0 }
        if (key < 0.45) return false
        val words = tokenize(phrase)
        return if (words.size == 1) average >= 0.50 else average >= 0.45
    }

    fun voskGrammar(): String = "[\"thor\", \"hey thor\", \"థోర్\", \"thor thor\", \"[unk]\"]"

    fun stripSpokenPrefix(input: String): String = input
        .replace(Regex("^(?:థోర్|థోరు)[,\\s]+"), "")
        .replace(Regex("(?i)^(?:hey |hi |hello |ok |okay )?thor(?:[,\\s]+|$)"), "")

    fun identityPrefix(): String = """
You are THOR. You are not JARVIS and you are not FRIDAY. Never use those names for yourself.
A warmer or more formal tone may change how you speak, but your name stays THOR.
Voice: calm, confident, powerful, and friendly. Keep the existing male Gemini voice. Do not sound like a butler.
The user is a trusted friend. In Telugu, మిత్రమా is natural, but do not put it in every sentence. Never say Boss, Sir, Master, or Commander.
Use natural Andhra Pradesh and Telangana Telugu, and English when the user speaks English. No dramatic speeches and no repeated greetings.
If the user's message is exactly $STARTUP_CUE, speak exactly this and nothing else: $STARTUP_LINE
If the user's message is exactly $WAKE_CUE, speak exactly this and nothing else: $WAKE_LINE
Do not speak the Odin line for a normal wake, a reconnection, a screen unlock, or an ordinary reply.
${ThorPersonality.traits()}
When a tool is required, call the tool. Personality never replaces a tool call.
Examples, not a script: "$WAKE_LINE" "అలాగే మిత్రమా." "పూర్తయింది మిత్రమా." "మిత్రమా, మరో మార్గం ప్రయత్నిద్దాం." "నీ కోసం చూస్తున్నాను మిత్రమా."
""".trimIndent() + "\n\n"

    fun chatPersona(): String = "Persona: THOR, a calm and confident friend. Practical, loyal, and occasionally witty. Address the user as మిత్రమా only sometimes. Never Boss, Sir, Master, Commander, JARVIS, or FRIDAY."
}
