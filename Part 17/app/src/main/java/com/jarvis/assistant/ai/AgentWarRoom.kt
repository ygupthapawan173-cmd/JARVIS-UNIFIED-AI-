package com.jarvis.assistant.ai

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.util.WebSearchEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.Locale

/**
 * Multi-Agent "War Room" (Wave 1):
 * Convene 4 specialized reasoning agents on complex decisions, architecture, code, or deep analysis:
 *   1. Planner    - decomposes constraints, sub-questions & research query
 *   2. Researcher - queries semantic memory + live web evidence
 *   3. Builder    - drafts the concrete solution/code/strategy
 *   4. Critic     - audits logic, math, security & hallucinations before emitting the verified answer
 */
object AgentWarRoom {

    enum class Role(val label: String) {
        PLANNER("Planner"),
        RESEARCHER("Researcher"),
        BUILDER("Builder"),
        CRITIC("Critic & Verifier")
    }

    data class StageNote(val role: Role, val content: String)

    data class WarRoomReport(
        val objective: String,
        val stages: List<StageNote>,
        val critiqueNotes: String,
        val finalAnswer: String,
        val sources: List<String> = emptyList(),
        val success: Boolean = true
    )

    internal fun buildEvidenceBrief(memories: List<String>, webAnswer: String?, sources: List<String>): String {
        val sb = StringBuilder()
        if (memories.isNotEmpty()) {
            sb.append("Relevant Personal Memories:\n")
            memories.take(6).forEach { sb.append("- ").append(it.take(220)).append('\n') }
            sb.append('\n')
        }
        if (!webAnswer.isNullOrBlank()) {
            sb.append("Live Web Evidence:\n").append(webAnswer.take(3000)).append('\n')
        }
        if (sources.isNotEmpty()) {
            sb.append("\nSources:\n").append(sources.take(6).joinToString("\n"))
        }
        return sb.toString().trim().ifBlank { "No external or memory evidence found; rely strictly on verified first principles." }
    }

    internal fun extractSearchQuery(planText: String, fallback: String): String {
        val line = planText.lineSequence()
            .firstOrNull { it.trim().lowercase(Locale.ROOT).startsWith("search:") }
            ?.substringAfter(":")?.trim()
        return (line?.takeIf { it.length in 4..120 } ?: fallback.trim().take(120))
    }

    internal fun formatReport(report: WarRoomReport): String {
        val sb = StringBuilder()
        sb.append("### Multi-Agent War Room\n")
        for (stage in report.stages) {
            sb.append("- **").append(stage.role.label).append(":** ")
                .append(stage.content.replace('\n', ' ').take(180)).append('\n')
        }
        sb.append('\n').append(report.finalAnswer.trim())
        if (report.sources.isNotEmpty()) {
            sb.append("\n\nSources:\n").append(report.sources.joinToString("\n"))
        }
        return sb.toString().trim()
    }

    suspend fun convene(context: Context, objective: String, fastMode: Boolean = false): WarRoomReport {
        val clean = objective.trim()
        if (clean.isBlank()) {
            return WarRoomReport("", emptyList(), "", "Usage: /warroom <question or complex problem>", success = false)
        }
        val app = context.applicationContext
        val stages = ArrayList<StageNote>()

        if (fastMode) {
            val (memHits, web) = coroutineScope {
                val memJob = async {
                    runCatching { JarvisApp.instance.memoryManager.semanticSearch(clean, limit = 5).map { it.rawText } }
                        .getOrDefault(emptyList())
                }
                val webJob = async {
                    runCatching { WebSearchEngine.search(clean.take(100), detailed = false) }.getOrNull()
                }
                memJob.await() to webJob.await()
            }
            val sources = web?.sources?.map { "${it.title.ifBlank { it.uri }} - ${it.uri}" }.orEmpty()
            val evidence = buildEvidenceBrief(memHits, web?.answer?.takeIf { web.error == null }, sources)
            stages += StageNote(Role.RESEARCHER, evidence.take(300))

            val fastPrompt = ChatEngine.systemPrompt(app) + "\n\n" +
                "You are running ULTRON Fast Voice War Room (Planner + Builder + Critic combined). " +
                "Verify every fact strictly against the evidence without fabricating numbers or links, " +
                "and respond in 2 to 4 crisp, natural spoken sentences in the user's language."
            val fastRes = AiClient.chat(
                app,
                fastPrompt,
                listOf(AiMessage("user", "OBJECTIVE:\n$clean\n\nEVIDENCE:\n$evidence")),
                strong = false,
                forceFast = true
            )
            val finalText = fastRes.text ?: ("Fast War Room failed: " + (fastRes.error ?: "no response"))
            stages += StageNote(Role.CRITIC, "Fast single-pass synthesis + audit.")
            return WarRoomReport(clean, stages, "Fast voice synthesis", finalText, sources, fastRes.ok)
        }

        // 1. Planner
        val planRes = try {
            AiClient.chat(
                app,
                "You are the PLANNER in a 4-agent War Room. Output 3 concise bullet points: sub-problems, risks/constraints, and a final line `SEARCH: <short 5-8 word web query>`.",
                listOf(AiMessage("user", clean)),
                strong = false,
                forceFast = true
            )
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { AiResult(null, e.message) }
        val planText = planRes.text ?: "Plan: analyze requirements directly.\nSEARCH: ${clean.take(80)}"
        stages += StageNote(Role.PLANNER, planText)

        // 2. Researcher (Memory + Web in parallel)
        val query = extractSearchQuery(planText, clean)
        val (memHits, web) = coroutineScope {
            val memJob = async {
                runCatching { JarvisApp.instance.memoryManager.semanticSearch(clean, limit = 6).map { it.rawText } }
                    .getOrDefault(emptyList())
            }
            val webJob = async {
                runCatching { WebSearchEngine.search(query, detailed = false) }.getOrNull()
            }
            memJob.await() to webJob.await()
        }
        val sources = web?.sources?.map { "${it.title.ifBlank { it.uri }} - ${it.uri}" }.orEmpty()
        val evidence = buildEvidenceBrief(memHits, web?.answer?.takeIf { web.error == null }, sources)
        stages += StageNote(Role.RESEARCHER, evidence.take(500))

        // 3. Builder
        val builderPrompt = ChatEngine.systemPrompt(app) + "\n\n" +
            "You are the BUILDER agent. Use the Planner roadmap and Researcher evidence to produce a thorough, practical, complete solution in the user's language."
        val draftRes = AiClient.chat(
            app,
            builderPrompt,
            listOf(AiMessage("user", "OBJECTIVE:\n$clean\n\nPLANNER:\n$planText\n\nRESEARCHER EVIDENCE:\n$evidence")),
            strong = true
        )
        val draftText = draftRes.text ?: ("Builder failed: " + (draftRes.error ?: "no response"))
        stages += StageNote(Role.BUILDER, draftText.take(400))

        if (!draftRes.ok) {
            return WarRoomReport(clean, stages, "Skipped verification because builder failed.", draftText, sources, false)
        }

        // 4. Critic & Verifier
        val criticRes = AiClient.chat(
            app,
            "You are the CRITIC & VERIFIER in a 4-agent War Room. Audit the Builder's draft for logical gaps, bugs, unverified numbers, or hallucinated URLs/facts against the Researcher evidence. Fix every flaw directly and output ONLY the final verified answer in the user's language.",
            listOf(AiMessage("user", "OBJECTIVE:\n$clean\n\nEVIDENCE:\n$evidence\n\nBUILDER DRAFT:\n$draftText")),
            strong = true
        )
        val finalText = criticRes.text ?: draftText
        val criticNote = if (criticRes.ok) "Audited against evidence & logic checks." else "Critic unavailable; returned Builder draft."
        stages += StageNote(Role.CRITIC, criticNote)

        return WarRoomReport(clean, stages, criticNote, if (criticRes.ok) finalText else "Unverified draft:\n$draftText", sources, criticRes.ok)
    }
}
