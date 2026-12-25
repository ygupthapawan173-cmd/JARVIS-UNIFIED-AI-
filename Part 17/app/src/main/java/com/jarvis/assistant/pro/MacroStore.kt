package com.jarvis.assistant.pro

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService
import com.jarvis.assistant.security.SecurityGate
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Named multi-step UI / app macros. Saving is local; execution ALWAYS prompts the user
 * via SecurityGate.approve(..., destructive = true) before touching UI controls.
 */
object MacroStore {
    private const val PREFS = "jarvis_macros"
    private const val KEY = "items"
    private const val MAX = 25

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun list(c: Context): JSONArray = try {
        JSONArray(p(c).getString(KEY, "[]"))
    } catch (_: Exception) {
        JSONArray()
    }

    private fun write(c: Context, arr: JSONArray) {
        p(c).edit().putString(KEY, arr.toString()).apply()
    }

    fun save(c: Context, nameRaw: String, steps: List<String>): String? {
        val name = nameRaw.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").take(40)
        val cleanSteps = steps.map { it.trim() }.filter { it.isNotBlank() }.take(15)
        if (name.length < 2 || cleanSteps.isEmpty()) return "Macro needs a name and at least one step."
        val arr = list(c)
        val kept = JSONArray()
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            if (row.optString("name") != name) kept.put(row)
        }
        while (kept.length() >= MAX) kept.remove(0)
        kept.put(JSONObject().put("name", name).put("steps", JSONArray(cleanSteps)).put("createdAt", System.currentTimeMillis()))
        write(c, kept)
        return null
    }

    fun delete(c: Context, nameRaw: String): Boolean {
        val name = nameRaw.trim().lowercase(Locale.ROOT)
        val arr = list(c)
        val kept = JSONArray()
        var removed = false
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            if (row.optString("name") == name) removed = true else kept.put(row)
        }
        if (removed) write(c, kept)
        return removed
    }

    suspend fun run(c: Context, nameRaw: String, result: JSONObject) {
        val name = nameRaw.trim().lowercase(Locale.ROOT)
        val arr = list(c)
        var found: JSONObject? = null
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            if (row.optString("name") == name) found = row
        }
        if (found == null) {
            result.put("success", false)
            result.put("message", "Macro '$name' not found.")
            return
        }
        val stepsArr = found.optJSONArray("steps") ?: JSONArray()
        val steps = (0 until stepsArr.length()).mapNotNull { stepsArr.optString(it).takeIf { s -> s.isNotBlank() } }
        val ok = SecurityGate.approve(c, "Run UI macro: $name", steps.joinToString(" -> ").take(300), true)
        if (!ok) {
            result.put("success", false)
            result.put("message", "Macro canceled by user.")
            return
        }
        val executed = mutableListOf<String>()
        for (step in steps) {
            val kind = step.substringBefore(":").lowercase(Locale.ROOT).trim()
            val arg = step.substringAfter(":", "").trim()
            when (kind) {
                "open" -> {
                    val pm = c.packageManager
                    val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    val match = pm.queryIntentActivities(main, PackageManager.MATCH_ALL).firstOrNull {
                        it.loadLabel(pm).toString().contains(arg, true) || it.activityInfo.packageName.contains(arg, true)
                    }
                    val intent = match?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
                    if (intent != null) {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        c.startActivity(intent)
                        executed.add("opened $arg")
                    } else executed.add("app '$arg' not found")
                }
                "wait" -> {
                    val ms = (arg.toLongOrNull() ?: 600L).coerceIn(100L, 5_000L)
                    delay(ms)
                    executed.add("waited ${ms}ms")
                }
                "tap_text" -> {
                    val svc = JarvisAccessibilityService.instance
                    if (svc != null && svc.clickNodeWithText(arg)) executed.add("tapped '$arg'")
                    else executed.add("could not find '$arg'")
                }
                "scroll" -> {
                    val down = !arg.equals("up", true)
                    val okScroll = if (down) {
                        JarvisAccessibilityService.swipeNormalized(500, 750, 500, 250, 320L)
                    } else {
                        JarvisAccessibilityService.swipeNormalized(500, 250, 500, 750, 320L)
                    }
                    if (okScroll) executed.add(if (down) "scrolled down" else "scrolled up")
                    else executed.add("accessibility service not ready")
                }
                else -> executed.add("noted: $step")
            }
        }
        result.put("success", true)
        result.put("executed", JSONArray(executed))
        result.put("message", "Macro '$name' ran: ${executed.joinToString(", ")}")
    }
}
