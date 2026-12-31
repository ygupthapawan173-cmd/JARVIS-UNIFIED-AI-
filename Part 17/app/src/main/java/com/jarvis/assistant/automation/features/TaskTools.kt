package com.jarvis.assistant.automation.features

import android.content.Context
import com.jarvis.assistant.automation.agent.AgentTaskEngine
import com.jarvis.assistant.evolution.TaskLedger
import org.json.JSONObject
import java.util.UUID

/** A spoken plan that is still there after the process stops. Wait for unlock only for UI steps. Continue non-UI work in the background. */
object TaskTools {
    private const val PREFS = "jarvis_task_ledger"
    private const val KEY = "task"
    private val names = setOf("start_task", "continue_task", "complete_step", "cancel_task")

    fun handles(name: String) = name in names

    fun declarations() = listOf(
        FeatureTools.decl(
            "start_task",
            "Save an ordered plan and keep it until it finishes, fails or the user cancels. The same request does not start a second copy. Telugu: ఈ పని మొదలుపెట్టు.",
            mapOf(
                "goal" to FeatureTools.prop("STRING", "What the user asked, unchanged."),
                "steps" to FeatureTools.prop("STRING", "Steps separated by new lines. At most 8.")
            ),
            listOf("goal")
        ),
        FeatureTools.decl("continue_task", "Read the saved plan after an interruption. Telugu: పని కొనసాగించు. Does not claim a step finished."),
        FeatureTools.decl(
            "complete_step",
            "Mark the current step finished only after it was verified, or failed.",
            mapOf("ok" to FeatureTools.prop("BOOLEAN", "True only when the step was verified.")),
            listOf("ok")
        ),
        FeatureTools.decl("cancel_task", "Stop the saved plan and the screen task. Telugu: పని ఆపు.")
    )

    @Synchronized fun execute(context: Context, name: String, args: JSONObject, result: JSONObject): Boolean {
        if (!handles(name)) return false
        if (TaskLedger.isCancel(args.optString("goal")) || name == "cancel_task") {
            cancel(context, result)
            return true
        }
        val current = load(context)
        when (name) {
            "start_task" -> {
                val steps = args.optString("steps").split('\n')
                val (task, duplicate) = TaskLedger.start(current, args.optString("goal"), steps, UUID.randomUUID().toString())
                save(context, task)
                result.put("success", true)
                result.put("duplicate", duplicate)
                result.put("message", if (duplicate) "That plan is already running. " + task.steps[task.index]
                else "Started. Next: " + task.steps.first())
            }
            "continue_task" -> {
                val pending = TaskLedger.pending(current)
                result.put("success", pending != null)
                result.put("message", if (pending == null) "No interrupted plan is waiting."
                else "The plan was interrupted. Next verified step is still: " + pending)
            }
            "complete_step" -> {
                if (current == null) {
                    FeatureTools.fail(result, "No plan is saved.")
                } else {
                    val next = TaskLedger.advance(current, args.optBoolean("ok"))
                    save(context, next)
                    result.put("success", next.status != TaskLedger.FAILED)
                    result.put("message", when (next.status) {
                        TaskLedger.DONE -> "The plan is finished."
                        TaskLedger.FAILED -> "Stopped on: " + current.steps.getOrElse(current.index) { current.goal }
                        else -> "Next: " + next.steps.getOrElse(next.index) { next.goal }
                    })
                }
            }
        }
        return true
    }

    @Synchronized fun plan(context: Context, alternative: String): String {
        val saved = load(context) ?: return "No saved plan."
        if (alternative.isBlank()) return buildString {
            append(saved.status).append(" · ").append(saved.goal)
            saved.steps.forEachIndexed { i, step ->
                append("\n").append(if (i < saved.index) "✓ " else if (i == saved.index) "→ " else "· ").append(step)
            }
        }
        if (saved.status != TaskLedger.FAILED) return "Only a failed step can be revised."
        val steps = com.jarvis.assistant.ultron.UltronPolicy.replan(saved.steps,saved.index,alternative)
            ?: return "Supply a different next step and remaining steps, one per line, up to eight total."
        save(context,saved.copy(steps=steps,status=TaskLedger.RUNNING))
        return "Revised. No action executed. Next: " + steps[saved.index]
    }

    fun pendingLine(context: Context): String {
        val step = TaskLedger.pending(load(context)) ?: return ""
        return "\n[INTERRUPTED PLAN]: Next step still waiting: " + step +
            ". Do not mark it done until it is verified. Wait for unlock only for UI steps. Continue non-UI work in the background."
    }

    fun backgroundStep(c: Context): Boolean {
        val step = TaskLedger.pending(load(c)) ?: return false
        return Regex("(?i)^(web search|search the web|calculate|timer|alarm|weather|translate|summarize|లెక్కించు|వాతావరణం|టైమర్|అలారం)").containsMatchIn(step.trim())
    }

    @Synchronized fun suspendForScreen(context: Context) {
        val task = load(context) ?: return
        val step = TaskLedger.pending(task) ?: return
        if (Regex("(?i)tap|click|scroll|swipe|open app|screen|ట్యాప్|స్క్రోల్|స్క్రీన్").containsMatchIn(step))
            save(context, TaskLedger.pauseForScreen(task))
    }

    @Synchronized fun resumeFromScreen(context: Context) {
        save(context, TaskLedger.resumeAfterScreen(load(context)))
    }

    @Synchronized fun cancelSaved(context: Context) {
        com.jarvis.assistant.automation.accessibility.TeachTask.stopAll()
        save(context, TaskLedger.cancel(load(context)))
    }

    private fun cancel(context: Context, result: JSONObject) {
        com.jarvis.assistant.automation.accessibility.TeachTask.stopAll()
        save(context, TaskLedger.cancel(load(context)))
        runCatching { AgentTaskEngine.requestCancellation() }
        result.put("success", true)
        result.put("message", "The plan is cancelled.")
    }

    private fun load(context: Context): TaskLedger.Task? =
        TaskLedger.decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    private fun save(context: Context, task: TaskLedger.Task?) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (task == null) edit.remove(KEY) else edit.putString(KEY, TaskLedger.encode(task))
        edit.apply()
    }
}
