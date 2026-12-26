package com.jarvis.assistant.ai

import android.content.Context
import com.jarvis.assistant.automation.features.FeatureTools
import com.jarvis.assistant.security.SecurityGate
import com.jarvis.assistant.util.WebSearchEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Autonomous Goal Engine (Wave 1):
 * Decomposes a multi-step user objective into a tracked execution ledger,
 * invokes existing THOR tools (search, memory, briefings, expenses, JS sandbox, tasks),
 * enforces SecurityGate confirmation on mutating/destructive steps, self-recovers on failures,
 * and returns a verified final synthesis.
 */
object GoalEngine {

    enum class Status { IDLE, PLANNING, RUNNING, COMPLETED, FAILED }
    enum class StepStatus { PENDING, RUNNING, COMPLETED, RECOVERED, SKIPPED, FAILED }

    data class GoalStep(
        val index: Int,
        val title: String,
        val toolName: String,
        val argsJson: String = "{}",
        val requiresApproval: Boolean = false,
        val status: StepStatus = StepStatus.PENDING,
        val output: String = ""
    )

    data class GoalLedger(
        val goalId: String,
        val objective: String,
        val status: Status,
        val steps: List<GoalStep>,
        val summary: String = ""
    )

    private const val MAX_STEPS = 6

    private val MUTATING_TOOLS = setOf(
        "schedule_reminder", "schedule_task", "cancel_scheduled",
        "code_write_file", "code_edit_file", "code_delete_file",
        "macro_manage", "compose_sms", "safety_control", "productivity_add"
    )

    private val _ledger = MutableStateFlow<GoalLedger?>(null)
    val ledger: StateFlow<GoalLedger?> = _ledger.asStateFlow()

    private val NATURAL_RISK = Regex("(?i)\\b(delete|remove|wipe|purge|factory\\s+reset|transfer\\s+money|send\\s+money|payment)\\b")

    internal fun needsApproval(toolName: String, argsJson: String, explicitFlag: Boolean): Boolean {
        if (explicitFlag) return true
        val lower = toolName.lowercase(Locale.ROOT)
        if (lower in MUTATING_TOOLS) return true
        return SecurityGate.isDestructive(argsJson) || NATURAL_RISK.containsMatchIn(argsJson)
    }

    internal fun parsePlanJson(raw: String, objective: String): List<GoalStep> {
        val cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        val start = cleaned.indexOf('[')
        val end = cleaned.lastIndexOf(']')
        if (start >= 0 && end > start) {
            try {
                val arr = JSONArray(cleaned.substring(start, end + 1))
                val parsed = ArrayList<GoalStep>()
                val count = minOf(arr.length(), MAX_STEPS)
                for (i in 0 until count) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val title = obj.optString("title", "").trim().ifBlank { "Step ${i + 1}" }
                    val tool = obj.optString("tool", "reason").trim().ifBlank { "reason" }
                    val args = obj.optJSONObject("args")?.toString() ?: "{}"
                    val explicitApproval = obj.optBoolean("approval", false)
                    parsed += GoalStep(
                        index = i + 1,
                        title = title.take(140),
                        toolName = tool,
                        argsJson = args,
                        requiresApproval = needsApproval(tool, "$title $args", explicitApproval)
                    )
                }
                if (parsed.isNotEmpty()) return parsed
            } catch (_: Exception) {
            }
        }
        return listOf(
            GoalStep(1, "Gather relevant context & facts", "semantic_memory_search", JSONObject().put("query", objective.take(120)).toString()),
            GoalStep(2, "Verify fresh external details if needed", "web_search", JSONObject().put("query", objective.take(120)).toString()),
            GoalStep(3, "Synthesize complete solution for goal", "reason", "{}")
        )
    }

    internal fun formatLedger(ledger: GoalLedger, finalAnswer: String): String {
        val sb = StringBuilder()
        sb.append("### Autonomous Goal Complete\n")
        sb.append("**Objective:** ").append(ledger.objective).append("\n\n")
        sb.append("**Execution Ledger:**\n")
        for (s in ledger.steps) {
            val badge = when (s.status) {
                StepStatus.COMPLETED -> "[DONE]"
                StepStatus.RECOVERED -> "[RECOVERED]"
                StepStatus.SKIPPED -> "[SKIPPED]"
                StepStatus.FAILED -> "[FAILED]"
                StepStatus.RUNNING -> "[RUNNING]"
                StepStatus.PENDING -> "[PENDING]"
            }
            sb.append(s.index).append(". ").append(badge).append(" **").append(s.title).append("** (`").append(s.toolName).append("`)\n")
            if (s.output.isNotBlank()) sb.append("   -> ").append(s.output.replace('\n', ' ').take(180)).append('\n')
        }
        sb.append('\n').append(finalAnswer.trim())
        return sb.toString().trim()
    }

    suspend fun run(context: Context, objective: String, fastMode: Boolean = false): String {
        val cleanGoal = objective.trim()
        if (cleanGoal.isBlank()) return "Usage: /goal <what you want THOR to achieve step-by-step>"
        val app = context.applicationContext
        val goalId = UUID.randomUUID().toString().take(8)
        _ledger.value = GoalLedger(goalId, cleanGoal, Status.PLANNING, emptyList())

        val stepCap = if (fastMode) 3 else 5
        val planPrompt = """
You are THOR's Autonomous Goal Planner. Break the user's goal into at most $stepCap concrete steps.
Output ONLY a raw JSON array of objects:
[{"title":"short action","tool":"<tool_name>","args":{...},"approval":false}]
Allowed tool names:
- "semantic_memory_search" (args: {"query":"..."})
- "web_search" (args: {"query":"..."})
- "daily_briefing" (args: {})
- "expense_tracker" (args: {"action":"summary","days":30})
- "productivity_list" (args: {"type":"todo"})
- "productivity_add" (args: {"type":"todo","text":"..."})
- "schedule_reminder" (args: {"text":"...","minutes_from_now":30})
- "code_run_js" (args: {"code":"..."})
- "war_room" (args: {"objective":"..."})
- "reason" (args: {}) for pure analysis/writing steps
Only include safe factual steps; mark "approval":true if the step changes schedules, notes, or files.
""".trimIndent()

        val planReply = try {
            AiClient.chat(
                app,
                planPrompt,
                listOf(AiMessage("user", "GOAL: $cleanGoal")),
                strong = !fastMode,
                forceFast = fastMode
            )
        } catch (e: CancellationException) {
            _ledger.value = GoalLedger(goalId, cleanGoal, Status.FAILED, emptyList(), "Cancelled")
            throw e
        } catch (e: Exception) {
            AiResult(null, e.message)
        }

        val steps = parsePlanJson(planReply.text.orEmpty(), cleanGoal).take(stepCap).toMutableList()
        _ledger.value = GoalLedger(goalId, cleanGoal, Status.RUNNING, steps.toList())

        val scratch = StringBuilder()
        if (fastMode) {
            // Run non-approval independent read tools concurrently first, then any sequential/approval steps
            val parallelIndices = steps.indices.filter { !steps[it].requiresApproval && steps[it].toolName.lowercase(Locale.ROOT) != "reason" }
            if (parallelIndices.size > 1) {
                parallelIndices.forEach { idx -> steps[idx] = steps[idx].copy(status = StepStatus.RUNNING) }
                _ledger.value = GoalLedger(goalId, cleanGoal, Status.RUNNING, steps.toList())
                val parallelResults = coroutineScope {
                    parallelIndices.map { idx ->
                        async { idx to executeSingleStep(app, cleanGoal, steps[idx], "") }
                    }.awaitAll()
                }
                for ((idx, execResult) in parallelResults) {
                    val done = if (execResult.first) {
                        steps[idx].copy(status = StepStatus.COMPLETED, output = execResult.second)
                    } else {
                        steps[idx].copy(status = StepStatus.FAILED, output = execResult.second)
                    }
                    steps[idx] = done
                    scratch.append("Step ").append(done.index).append(" [").append(done.title).append("]: ")
                        .append(done.output.take(900)).append("\n\n")
                }
                _ledger.value = GoalLedger(goalId, cleanGoal, Status.RUNNING, steps.toList())
            }
        }

        for (i in steps.indices) {
            if (steps[i].status != StepStatus.PENDING) continue
            var step = steps[i].copy(status = StepStatus.RUNNING)
            steps[i] = step
            _ledger.value = GoalLedger(goalId, cleanGoal, Status.RUNNING, steps.toList())

            if (step.requiresApproval) {
                val allowed = SecurityGate.approve(
                    app,
                    "Autonomous Goal Step ${step.index}/${steps.size}",
                    "${step.title} (${step.toolName})",
                    SecurityGate.isDestructive(step.argsJson)
                )
                if (!allowed) {
                    step = step.copy(status = StepStatus.SKIPPED, output = "Skipped (user declined confirmation)")
                    steps[i] = step
                    _ledger.value = GoalLedger(goalId, cleanGoal, Status.RUNNING, steps.toList())
                    continue
                }
            }

            var execResult = executeSingleStep(app, cleanGoal, step, scratch.toString())
            if (!execResult.first && !fastMode) {
                val recovery = recoverStep(app, cleanGoal, step, execResult.second, scratch.toString())
                step = if (recovery.first) {
                    step.copy(status = StepStatus.RECOVERED, output = recovery.second)
                } else {
                    step.copy(status = StepStatus.FAILED, output = execResult.second)
                }
            } else if (!execResult.first) {
                step = step.copy(status = StepStatus.FAILED, output = execResult.second)
            } else {
                step = step.copy(status = StepStatus.COMPLETED, output = execResult.second)
            }

            steps[i] = step
            scratch.append("Step ").append(step.index).append(" [").append(step.title).append("]: ")
                .append(step.output.take(1200)).append("\n\n")
            _ledger.value = GoalLedger(goalId, cleanGoal, Status.RUNNING, steps.toList())
        }

        val finalPrompt = ChatEngine.systemPrompt(app) + "\n\n" + if (fastMode) {
            "Summarize verified goal accomplishments cleanly in 2 to 4 crisp spoken sentences in the user's language."
        } else {
            "You just executed an Autonomous Goal plan. Summarize verified accomplishments clearly in the user's language, " +
                "highlight any skipped/failed steps honestly without inventing missing results, and give the concrete deliverable."
        }
        val synth = AiClient.chat(
            app,
            finalPrompt,
            listOf(AiMessage("user", "GOAL:\n$cleanGoal\n\nSTEP OUTPUTS:\n$scratch")),
            strong = !fastMode,
            forceFast = fastMode
        )
        val answer = if (synth.ok) synth.text!! else scratch.toString().ifBlank { "Goal run finished without a model summary." }
        val anyOk = steps.any { it.status == StepStatus.COMPLETED || it.status == StepStatus.RECOVERED }
        val finalLedger = GoalLedger(goalId, cleanGoal, if (anyOk) Status.COMPLETED else Status.FAILED, steps.toList(), answer)
        _ledger.value = finalLedger
        return if (fastMode) answer.trim() else formatLedger(finalLedger, answer)
    }

    private suspend fun executeSingleStep(context: Context, goal: String, step: GoalStep, priorContext: String): Pair<Boolean, String> {
        return try {
            when (val tool = step.toolName.lowercase(Locale.ROOT)) {
                "reason" -> {
                    val r = AiClient.chat(
                        context,
                        "Execute this single step accurately based only on prior verified context and sound reasoning. Reply concisely.",
                        listOf(AiMessage("user", "GOAL: $goal\nSTEP: ${step.title}\nPRIOR RESULTS:\n$priorContext")),
                        strong = true
                    )
                    if (r.ok) true to r.text!! else false to (r.error ?: "Reasoning call failed")
                }
                "web_search" -> {
                    val q = runCatching { JSONObject(step.argsJson).optString("query") }.getOrNull().orEmpty().ifBlank { step.title }
                    val res = WebSearchEngine.search(q, detailed = false)
                    if (res.error != null && res.answer.isBlank()) false to (res.error)
                    else true to (res.answer + if (res.sources.isNotEmpty()) "\nSources: " + res.sources.take(3).joinToString { it.uri } else "")
                }
                "war_room" -> {
                    val obj = runCatching { JSONObject(step.argsJson).optString("objective") }.getOrNull().orEmpty().ifBlank { goal }
                    val report = AgentWarRoom.convene(context, obj)
                    true to report.finalAnswer
                }
                else -> {
                    if (!FeatureTools.handles(tool)) return false to "Unsupported tool: $tool"
                    val args = runCatching { JSONObject(step.argsJson) }.getOrElse { JSONObject() }
                    val result = JSONObject()
                    FeatureTools.execute(context, tool, args, result)
                    val ok = result.optBoolean("success", true)
                    val text = result.optString("message").ifBlank { result.toString() }
                    ok to text.take(1500)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false to (e.message ?: "Step error")
        }
    }

    private suspend fun recoverStep(context: Context, goal: String, step: GoalStep, error: String, priorContext: String): Pair<Boolean, String> {
        val r = AiClient.chat(
            context,
            "A goal step failed (`${step.toolName}` -> $error). Provide a safe, honest fallback or workaround using available prior evidence without fabricating execution.",
            listOf(AiMessage("user", "GOAL: $goal\nFAILED STEP: ${step.title}\nPRIOR:\n$priorContext")),
            strong = false
        )
        return if (r.ok) true to r.text!! else false to error
    }
}
