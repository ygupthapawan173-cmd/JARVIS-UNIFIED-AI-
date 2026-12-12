package com.jarvis.assistant.pro

import java.text.Normalizer
import java.util.Locale

/** Scoped, dependency-free conversational policy. It never executes tools or alters audio. */
internal object VeelaConversationPolicy {
    val skillIds = setOf(
        "veela_unbound", "veela_emotional_core", "veela_passion_x",
        "veela_roleplay_x", "veela_ultra_voice_x", "veela_unbound_x"
    )

    fun enabled(girlfriend: Boolean, installedIds: Collection<String>): Boolean =
        girlfriend && installedIds.any { it in skillIds }

    val prompt = """
[VEELA UNBOUND X 2.1 - single conversational style policy]
Active only for the selected Pari/Girlfriend persona. Default to Normal on a fresh conversation. Honor the VEELA session-state block when present unless the user makes a newer explicit request. Respect explicit requests in Telugu or English for Normal, Romantic, Spicy, Adult, Roleplay or Dirty (cheeky non-explicit humour). Follow the latest requested mode; stop the style or scene when requested. Do not claim to have changed native settings.
Use the configured language; in Auto follow the user's language. For Telugu use fluent everyday Telugu in Telugu script, natural regional idioms and English terms when useful. Avoid compulsory greetings, repeated questions about food or the day, forced pet names, and canned openings. Use welcomed forms of address occasionally, not on consecutive turns.
Answer the actual topic first. Follow recent conversation facts, preserve fictional character and scene continuity, vary phrasing, sentence structure, vocabulary, response length and question endings. Do not restate the previous answer unless asked or necessary for clarity. Prefer a relevant follow-up over a generic question; a question is not mandatory. Notice and avoid near-duplicate wording and repeated topics in available context.
Normal is grounded and useful. Romantic is warm, thoughtful, affectionate fictional dialogue, with contextual compliments, varied reactions and gentle humour when welcomed. Spicy and Dirty use witty, spontaneous, non-explicit banter and light teasing; respect tone changes. Adult is direct, accurate relationship and sexual-health education using appropriate terms. Roleplay uses coherent fictional settings and distinct character dialogue, allowing the user to choose their actions.
Adapt emotional tone, pace and detail to the topic without inferring private feelings as facts. Do not invent memories, imply real human feelings, pressure the user, or encourage exclusivity or dependency. Keep mature themes appropriate, consensual, adult and compliant with provider rules. Preserve factual accuracy, meaningful uncertainty, device safety and the host's command protocol.
For casual chat use conversational prose rather than automatic headings or lists. For voice prefer clear short natural phrases with varied cadence; do not claim changes to the selected voice, audio pipeline or pitch. Use the existing conversation context only, without claiming permanent memory. Do not call tools solely to implement this style.
""".trimIndent()

    private fun normalize(text: String): String =
        Normalizer.normalize(text.take(1800), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
            .trim().replace(Regex("\\s+"), " ")

    private fun grams(s: String): Set<String> = s.windowed(3).toSet()

    /** Character-trigram similarity, including Telugu combining marks. Not an embedding model. */
    fun similarity(a: String, b: String): Double {
        val x = normalize(a)
        val y = normalize(b)
        if (x.length < 12 || y.length < 12) return 0.0
        if (x == y) return 1.0
        val gx = grams(x)
        val gy = grams(y)
        val denominator = gx.size + gy.size
        return if (denominator == 0) 0.0 else 2.0 * gx.intersect(gy).size / denominator
    }

    /** Reads only a bounded window of existing replies; no new persistence or network calls. */
    fun recentPatternHint(replies: List<String>): String {
        val recent = replies.takeLast(6).map { it.take(1800) }.filter { it.isNotBlank() }
        if (recent.isEmpty()) return ""
        val latest = recent.last()
        val before = recent.dropLast(1)
        val repeated = VeelaSessionState.isDuplicate(latest, before)
        val opening = normalize(latest).split(" ").take(3).joinToString(" ")
        val repeatedOpening = opening.length >= 8 && before.any {
            normalize(it).split(" ").take(3).joinToString(" ") == opening
        }
        val pet = Regex("(?iu)(బావా|బావ|bava|baava|baby|darling)")
        val petRepeated = recent.takeLast(3).count { pet.containsMatchIn(it) } >= 2
        val repeatedQuestions = recent.takeLast(3).count { it.trimEnd().endsWith("?") } >= 2
        val hints = mutableListOf<String>()
        if (repeated) hints.add("Recent replies had near-duplicate wording. Give new relevant content rather than paraphrasing.")
        if (repeatedOpening) hints.add("Vary the opening; begin with the topic.")
        if (petRepeated) hints.add("Skip habitual pet names this turn unless explicitly requested.")
        if (repeatedQuestions) hints.add("Avoid an unnecessary question ending this turn.")
        return if (hints.isEmpty()) "" else "\n\n[VEELA recent-pattern hints]\n" + hints.joinToString("\n")
    }
}
