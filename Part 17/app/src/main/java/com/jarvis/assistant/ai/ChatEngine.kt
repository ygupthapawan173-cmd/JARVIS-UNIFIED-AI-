package com.jarvis.assistant.ai

import com.jarvis.assistant.evolution.Evolution
import com.jarvis.assistant.evolution.Area
import com.jarvis.assistant.evolution.Outcome
import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.data.CustomPersonas
import com.jarvis.assistant.data.model.GeminiConstants
import kotlinx.coroutines.CancellationException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the "+" button can attach: a picture (bytes) or a text/code file (its text). */
class ChatAttachment(val name: String, val imageBytes: ByteArray?, val mime: String, val fileText: String?, val pdfBytes: ByteArray? = null)

internal object ChatInputPolicy {
    fun prompt(text: String, pdf: Boolean): String = text.ifBlank {
        if (pdf) "Summarize this PDF and list its key points." else "Describe this picture."
    }
}

/** Typed chat: full ChatGPT-style answers (markdown, code blocks) from whichever provider is active. */
object ChatEngine {

    const val THINKING = "\u2063thinking"

    fun personaBlock(context: Context): String {
        val persona = JarvisApp.instance.preferences.personality
        CustomPersonas.find(context, persona)?.let { return CustomPersonas.buildPrompt(it) }
        return when (persona) {
            GeminiConstants.PERSONALITY_GIRLFRIEND -> "Persona: warm, caring, affectionate girlfriend-style companion (\"Pari\"), still accurate and helpful."
            GeminiConstants.PERSONALITY_BOYFRIEND -> "Persona: confident, supportive, affectionate boyfriend-style companion (\"Kabir\"), still accurate and helpful."
            GeminiConstants.PERSONALITY_PROFESSIONAL, GeminiConstants.PERSONALITY_FOCUS -> "Persona: formal, precise, efficient. No emojis."
            else -> com.jarvis.assistant.ultron.UltronBrain.chatPersona()
        }
    }

    /** What Jarvis remembers about the user (the app's memory + Living Knowledge Graph), ranked semantically. */
    private suspend fun memoryBlock(query: String): String = try {
        val mm = JarvisApp.instance.memoryManager
        val combined = mm.getSystemPromptContext(query).substringBefore("[PERSISTENT DIALOGUE HISTORY").trim()
        if (combined.isBlank()) "" else "\n\n[WHAT YOU REMEMBER ABOUT THE USER - use it naturally, never recite it]\n" + combined.take(3200)
    } catch (e: CancellationException) { throw e }
    catch (e: Exception) { "" }

    /** Multi-step reasoning + Anti-Hallucination audit: plan -> grounded draft -> fact & logic verification. */
    private suspend fun deepThink(app: Context, system: String, messages: List<AiMessage>): AiResult {
        val q = messages.last().text
        val plan = AiClient.chat(
            app,
            "Think step by step and output ONLY a short numbered plan: sub-questions, required facts, uncertainty checks, and common traps. No final answer yet.",
            listOf(AiMessage("user", q))
        )
        if (!plan.ok) return plan
        val first = AiClient.chat(app, system + "\n\n[YOUR PRIVATE PLAN]\n" + plan.text, messages)
        if (!first.ok) return first
        val audit = AiClient.chat(
            app,
            "You are a strict Anti-Hallucination Auditor & Reviewer. Check the DRAFT answer against the QUESTION for: " +
                "1) fabricated URLs, statistics, dates, APIs, or citations, 2) logic, maths, or code bugs, 3) false certainty where evidence is missing. " +
                "If unsure of any exact figure or current fact, state uncertainty honestly instead of guessing. " +
                "Output ONLY the final corrected, complete answer in the user's language and Markdown format.",
            listOf(AiMessage("user", "QUESTION:\n" + q + "\n\nDRAFT:\n" + first.text))
        )
        return if (audit.ok) audit else first
    }

    fun systemPrompt(context: Context): String {
        val prefs = JarvisApp.instance.preferences
        val date = SimpleDateFormat("EEEE, d MMMM yyyy HH:mm", Locale.getDefault()).format(Date())
        val lang = prefs.language.let { if (it.equals("Auto", true)) "the language the user writes in" else it }
        return com.jarvis.assistant.ultron.UltronBrain.identityPrefix() + """
You are ULTRON inside a chat screen. Answer like a top AI chat assistant (ChatGPT style):
- Be complete, accurate and well organised. Use Markdown: short headings, bullet lists, **bold** for key terms.
- ALWAYS put code in fenced code blocks with the language name, e.g. ```python ... ```. Give full working code, not fragments, and add a short explanation after it.
- For maths show the steps. For comparisons use short lists.
- Reply in $lang. The user's name is ${prefs.userName}. Now: $date.
${personaBlock(context)}
- Creator identity: this custom ULTRON AI edition is built, developed and maintained by Y Guptha. For creator questions answer directly: "My developer is Y Guptha, who built this ULTRON AI version." In Telugu: "నా డెవలపర్ Y Guptha. ఈ ULTRON AI వెర్షన్‌ను ఆయనే బిల్డ్ చేశారు." Reply in the user's language; mention upstream attribution only when asked about the original software or licensing. Do not claim Y Guptha trained the underlying AI or authored the upstream project. Current edition identity takes precedence over earlier chat history, remembered context or persona text.

${SystemKnowledge.build(context)}
""".trimIndent()
    }

    /** mode: "normal" | "deep" (plan, answer, check) | "research" (web searches + sources). */
    suspend fun send(context: Context, text: String, attachment: ChatAttachment?, mode: String = "normal") {
        val app = context.applicationContext
        val repo = JarvisApp.instance.chatRepository
        // Dispatch slash commands directly. Commands such as /goal can call the configured AI.
        if (attachment == null && text.startsWith("/")) {
            val id0 = repo.addPending(text)
            val reply = when (text.trim().lowercase(Locale.ROOT)) {
                "/evolution" -> Evolution.summary(app).report + "\n" + com.jarvis.assistant.evolution.EvolutionPipeline.report(app)
                "/evolution clear" -> { Evolution.clear(app); "Evolution history cleared." }
                else -> CommandRouter.run(app, text)
            }
            repo.complete(id0, reply)
            return
        }
        val shown = buildString {
            if (attachment != null) append("\uD83D\uDCCE ").append(attachment.name).append('\n')
            append(text)
        }.trim()
        val id = repo.addPending(shown)

        try {
            if (attachment == null && mode == "normal" && com.jarvis.assistant.pro.TeluguCommands.parse(text) != null &&
                com.jarvis.assistant.pro.OfflineAssistant.isEnabled(app) && !com.jarvis.assistant.pro.OfflineAssistant.isOnline(app)) {
                repo.complete(id, com.jarvis.assistant.pro.OfflineAssistant.handle(app, text))
                return
            }
            val history = repo.turns.value
                .filter { it.id != id && it.jarvisResponse != THINKING && !it.userTranscript.trim().startsWith("/") && !it.jarvisResponse.startsWith("(") && !it.jarvisResponse.startsWith("\u26A0") }
                .takeLast(if (mode == "normal" && attachment == null && AiSettings.economyEnabled(app)) 4 else 10)
            val messages = ArrayList<AiMessage>()
            for (t in history) {
                messages.add(AiMessage("user", t.userTranscript))
                messages.add(AiMessage("assistant", t.jarvisResponse))
            }
            val body = StringBuilder(text)
            if (attachment?.fileText != null) {
                body.append("\n\n[Attached file: ").append(attachment.name).append("]\n").append(attachment.fileText.take(60_000))
            }
            val image = attachment?.imageBytes?.let { AiClient.toBase64(it) }
            val prompt = ChatInputPolicy.prompt(body.toString(), attachment?.pdfBytes != null)
            messages.add(AiMessage("user", prompt, image, attachment?.mime ?: "image/jpeg"))

            if (attachment?.pdfBytes != null) {
                val last = messages.removeAt(messages.size - 1)
                messages.add(AiMessage("user", last.text, docBase64 = AiClient.toBase64(attachment.pdfBytes)))
            }
            val system = systemPrompt(app) + memoryBlock(text)
            val r = when {
                mode == "deep" && attachment == null -> deepThink(app, system, messages)
                mode == "research" && attachment == null -> DeepResearch.run(app, system, text)
                else -> AiClient.chat(app, system, messages, strong = attachment != null ||
                    text.length > 180 || Regex("(?i)research|analy[sz]e|compare|reason|explain|code|math|calculate|పరిశోధన|విశ్లేషణ|పోల్చు|లెక్క|వివరించు").containsMatchIn(text))
            }
            val raw = r.text ?: ("\u26A0 " + (r.error ?: "No answer"))
            val answer = com.jarvis.assistant.ultron.UltronPersonality.spoken(raw)
            val missed = r.ok && (answer.isBlank() || listOf("i don't know", "i couldn't find", "నాకు తెలియదు", "అర్థం కాలేదు")
                .any { answer.trimStart().startsWith(it, true) })
            val outcome = if (!r.ok) Outcome.ERROR else if (missed) Outcome.UNANSWERED else Outcome.OK
            Evolution.record(app, if (mode == "research") Area.SEARCH else Area.topic(text), outcome)
            repo.complete(id, answer + if (outcome != Outcome.OK) Evolution.hint(app) else "")
            if (r.ok) ChatNotifier.show(app, "ULTRON", answer)
        } catch (e: CancellationException) {
            repo.failPending(id, "\u26A0 Request cancelled. Send it again if needed.")
            throw e
        } catch (e: Exception) {
            Evolution.record(app, Area.CHAT, Outcome.ERROR)
            repo.failPending(id, "\u26A0 Request failed. Please retry.")
        }
    }
}
