package com.jarvis.assistant.pro

import java.text.Normalizer
import java.util.Locale

/** Separate bounded RAM state for typed chat and Live. No storage, audio or device actions. */
internal class VeelaSessionState {
    enum class Mode { NORMAL, ROMANTIC, SPICY, ADULT, ROLEPLAY, DIRTY }
    enum class Tone { NATURAL, WARM, CALM, PLAYFUL, DIRECT }
    data class Snapshot(val epoch: Long, val mode: Mode, val tone: Tone, val replies: List<String>) {
        fun promptHint(): String = "\n\n[VEELA session state]\nCurrent explicitly selected style: " +
            mode.name + ". Requested delivery: " + tone.name +
            ". Newer explicit user requests take precedence. Do not claim native settings changes or real emotions." +
            VeelaConversationPolicy.recentPatternHint(replies)
    }

    private var epoch = 0L
    private var active = false
    private var mode = Mode.NORMAL
    private var tone = Tone.NATURAL
    private val replies = java.util.ArrayDeque<String>()

    @Synchronized fun activate(enabled: Boolean) {
        if (active == enabled) return
        clear()
        active = enabled
    }

    @Synchronized fun reset() {
        clear()
        active = false
    }

    private fun clear() {
        epoch++
        mode = Mode.NORMAL
        tone = Tone.NATURAL
        replies.clear()
    }

    @Synchronized fun observeUser(text: String): Snapshot? {
        if (!active) return null
        parseMode(text)?.let {
            if (mode != it) {
                mode = it
                tone = Tone.NATURAL
            }
        }
        parseTone(text)?.let { tone = it }
        return snapshot()
    }

    @Synchronized fun snapshot(): Snapshot? =
        if (active) Snapshot(epoch, mode, tone, replies.toList()) else null

    @Synchronized fun remember(expectedEpoch: Long, reply: String): Boolean {
        if (!active || epoch != expectedEpoch || reply.isBlank()) return false
        val duplicate = isDuplicate(reply, replies.toList())
        if (replies.size >= 6) replies.removeFirst()
        replies.addLast(reply.take(1800))
        return duplicate
    }

    companion object {
        private fun normalized(text: String): String =
            Normalizer.normalize(text.take(1800), Normalizer.Form.NFKC)
                .lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
                .trim().replace(Regex("\\s+"), " ")

        private val labels = mapOf(
            Mode.NORMAL to listOf("normal", "నార్మల్", "సాధారణ"),
            Mode.ROMANTIC to listOf("romantic", "రొమాంటిక్", "రోమాంటిక్"),
            Mode.SPICY to listOf("spicy", "స్పైసీ"),
            Mode.ADULT to listOf("adult", "అడల్ట్"),
            Mode.ROLEPLAY to listOf("roleplay", "role play", "రోల్ ప్లే", "రోల్ప్లే"),
            Mode.DIRTY to listOf("dirty", "డర్టీ")
        )

        /** Whole utterance commands: questions about a mode never switch it. */
        fun parseMode(text: String): Mode? {
            if (text.trimEnd().endsWith("?")) return null
            val n = normalized(text)
            if (n in setOf("exit veela", "stop veela", "stop roleplay", "stop role play",
                    "return to normal", "back to normal", "వీలా ఆపు", "వేలా ఆపు",
                    "రోల్ ప్లే ఆపు", "నార్మల్ కి వెళ్ళు", "నార్మల్ కి వెళ్లు")) return Mode.NORMAL
            for ((mode, aliases) in labels) for (label in aliases) {
                val requests = setOf(label + " mode", "switch to " + label + " mode",
                    "activate " + label + " mode", "turn on " + label + " mode",
                    label + " mode on", label + " మోడ్", label + " మోడ్ ఆన్",
                    label + " మోడ్ ఆన్ చెయ్", label + " మోడ్ ఆన్ చేయి",
                    label + " మోడ్ లోకి వెళ్ళు", label + " మోడ్ లోకి వెళ్లు",
                    label + " మోడ్ పెట్టు", label + " mode on chey", label + " mode on cheya")
                if (n in requests) return mode
            }
            return null
        }

        private fun parseTone(text: String): Tone? = when (normalized(text)) {
            "speak calmly", "slow down", "నెమ్మదిగా మాట్లాడు", "ప్రశాంతంగా మాట్లాడు" -> Tone.CALM
            "be playful", "make me laugh", "సరదాగా మాట్లాడు" -> Tone.PLAYFUL
            "be gentle", "speak warmly", "ఆప్యాయంగా మాట్లాడు" -> Tone.WARM
            "be direct", "be serious", "సూటిగా మాట్లాడు", "సీరియస్ గా మాట్లాడు" -> Tone.DIRECT
            "normal tone", "సహజంగా మాట్లాడు" -> Tone.NATURAL
            else -> null
        }

        fun permitsRepeat(user: String): Boolean {
            val n = normalized(user)
            return Regex("(?i)\\b(repeat|again|restate|recap|same answer)\\b").containsMatchIn(n) ||
                listOf("మళ్ళీ", "మళ్లీ", "ఇంకోసారి", "మరోసారి", "రిపీట్").any(n::contains)
        }

        /** Bilingual concepts for frequent repetitive greetings, not a general embedding model. */
        private val concepts = mapOf(
            "day_check" to listOf("how was your day", "how did your day go", "how did today go",
                "how has your day been", "రోజు ఎలా గడిచింది", "రోజు ఎలా ఉంది", "రోజంతా ఎలా",
                "రోజు ఎలా అయింది", "ఈరోజు ఎలా గడిచింది"),
            "food_check" to listOf("did you eat", "have you eaten", "had your food", "had lunch",
                "తిన్నావా", "భోజనం చేశావా", "భోజనం చేసావా", "భోజనం అయ్యిందా"),
            "generic_check" to listOf("how are you", "how are things", "ఎలా ఉన్నావు",
                "ఎలా ఉన్నావ్", "బాగున్నావా")
        )

        private fun conceptSet(text: String): Set<String> {
            val n = normalized(text)
            return concepts.filterValues { phrases -> phrases.any(n::contains) }.keys
        }

        fun isDuplicate(candidate: String, recent: List<String>): Boolean {
            val n = normalized(candidate)
            if (n.length < 12) return false
            val c = conceptSet(candidate)
            return recent.takeLast(6).any { previous ->
                val old = normalized(previous)
                val lexical = VeelaConversationPolicy.similarity(candidate, previous) >= 0.78
                val semantic = c.isNotEmpty() && c == conceptSet(previous) &&
                    n.length <= 110 && old.length <= 110
                lexical || semantic
            }
        }

        fun eligibleForRewrite(user: String): Boolean =
            user.length in 1..240 && parseMode(user) == null && !permitsRepeat(user) &&
                !Regex("(?i)\\b(code|math|calculate|research|search|open|send|call|delete|password|otp|emergency|medical|diagnose|dose|price)\\b").containsMatchIn(user) &&
                listOf("లెక్క", "సెర్చ్", "ఓపెన్", "మెసేజ్", "కాల్", "డిలీట్", "పరిశోధన", "మందు", "ధర").none(user::contains)
    }
}

internal object VeelaChatSession {
    val state = VeelaSessionState()
}
