package com.jarvis.assistant.evolution

import org.json.JSONArray
import org.json.JSONObject

/** Survives process death as JSON. Does not run work in the background by itself. */
object TaskLedger {
    const val RUNNING = "running"
    const val PAUSED = "paused"
    const val DONE = "done"
    const val FAILED = "failed"
    const val CANCELLED = "cancelled"

    data class Task(val id: String, val goal: String, val steps: List<String>, val index: Int, val status: String)

    fun fingerprint(goal: String) = goal.lowercase().replace(Regex("\\s+"), " ").trim()

    fun isCancel(text: String): Boolean {
        val t = fingerprint(text)
        return t in setOf("cancel", "stop", "cancel task", "stop task", "ఆపు", "పని ఆపు", "ఆపేయ్")
    }

    fun start(current: Task?, goal: String, steps: List<String>, id: String): Pair<Task, Boolean> {
        val cleanGoal = goal.trim()
        if (current != null && current.status in setOf(RUNNING, PAUSED) && fingerprint(current.goal) == fingerprint(cleanGoal)) {
            return current to true
        }
        val cleanSteps = steps.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(8)
        val use = if (cleanSteps.isEmpty()) listOf(cleanGoal) else cleanSteps
        return Task(id, cleanGoal, use, 0, RUNNING) to false
    }

    fun advance(task: Task, ok: Boolean): Task {
        if (task.status != RUNNING) return task
        if (!ok) return task.copy(status = FAILED)
        val next = task.index + 1
        return if (next >= task.steps.size) task.copy(index = task.steps.size, status = DONE) else task.copy(index = next)
    }

    /** Screen off stops the next action. The same plan is still the one plan. */
    fun pauseForScreen(task: Task?): Task? =
        if (task?.status == RUNNING) task.copy(status = PAUSED) else task

    fun resumeAfterScreen(task: Task?): Task? =
        if (task?.status == PAUSED) task.copy(status = RUNNING) else task

    fun cancel(task: Task?): Task? =
        task?.takeIf { it.status == RUNNING || it.status == PAUSED }?.copy(status = CANCELLED) ?: task

    fun pending(task: Task?): String? =
        task?.takeIf { (it.status == RUNNING || it.status == PAUSED) && it.index < it.steps.size }?.let { it.steps[it.index] }

    fun encode(task: Task): String {
        val steps = JSONArray()
        task.steps.forEach { steps.put(it) }
        return JSONObject().put("id", task.id).put("goal", task.goal).put("steps", steps)
            .put("index", task.index).put("status", task.status).toString()
    }

    fun decode(raw: String?): Task? {
        if (raw.isNullOrBlank()) return null
        return try {
            val o = JSONObject(raw)
            val steps = ArrayList<String>()
            val arr = o.optJSONArray("steps") ?: JSONArray()
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { steps.add(it) }
            if (steps.isEmpty()) null else Task(o.optString("id"), o.optString("goal"), steps, o.optInt("index"), o.optString("status", RUNNING))
        } catch (_: Exception) {
            null
        }
    }
}
