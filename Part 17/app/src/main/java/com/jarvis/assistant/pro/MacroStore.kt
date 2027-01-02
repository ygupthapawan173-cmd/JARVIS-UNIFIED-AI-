package com.jarvis.assistant.pro

import android.content.Context
import com.jarvis.assistant.automation.accessibility.TeachTask
import com.jarvis.assistant.vision.ReplayScreen
import com.jarvis.assistant.vision.UiGroundingEngine
import android.content.Intent
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityNodeInfo
import com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService
import com.jarvis.assistant.automation.accessibility.PhoneUiPolicy
import com.jarvis.assistant.automation.pilot.PilotMode
import com.jarvis.assistant.security.SecurityGate
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Local Smart Automation routines. A saved routine is a bounded, named sequence
 * of explicit actions. Replay requires fresh user approval and stops at the first
 * step that cannot be performed. Secrets are never stored or typed.
 */
object MacroStore {
    private const val PREFS = "jarvis_macros"
    private const val KEY = "items"
    private const val MAX = 25
    private const val MAX_STEPS = 60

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
        val cleanSteps = steps.map { it.trim() }.filter { it.isNotBlank() }
        if (name.length < 2 || cleanSteps.isEmpty()) return "Routine needs a name and at least one step."
        if (cleanSteps.size > MAX_STEPS) return "A routine can contain at most $MAX_STEPS steps."
        val allowed = setOf("open", "wait", "tap_text", "type_text", "press", "scroll")
        for (step in cleanSteps) {
            val kind = step.substringBefore(":").lowercase(Locale.ROOT)
            val arg = step.substringAfter(":", "")
            if (kind !in allowed || arg.isBlank()) return "Unsupported or incomplete routine step: $step"
            if (kind == "type_text" && (arg.length > 500 || PhoneUiPolicy.secret(arg))) {
                return "Sensitive or oversized text cannot be stored in a routine."
            }
            if (kind == "tap_text" && (arg.length > 120 || PhoneUiPolicy.secret(arg))) {
                return "Sensitive or oversized control labels cannot be stored."
            }
            if (kind == "press" && arg.lowercase(Locale.ROOT) !in setOf("back", "home", "enter", "notifications")) {
                return "press supports back, home, enter, or notifications."
            }
            if (kind == "scroll" && arg.lowercase(Locale.ROOT) !in setOf("up", "down", "left", "right")) {
                return "scroll supports up, down, left, or right."
            }
            if (kind == "wait" && (arg.toLongOrNull() ?: -1L) !in 100L..5_000L) {
                return "wait must be between 100 and 5000 milliseconds."
            }
        }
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
        if (!TeachTask.mutex.tryLock()) return fail(result,"Another replay is running.")
        try {
            if (TeachTask.recording) return fail(result,"Finish recording first.")
            replay(c,nameRaw,result)
        } finally { TeachTask.mutex.unlock() }
    }

    private suspend fun replay(c: Context, nameRaw: String, result: JSONObject) {
        val ticket = TeachTask.current()
        val engine = UiGroundingEngine()
        val name = nameRaw.trim().lowercase(Locale.ROOT)
        val arr = list(c)
        var found: JSONObject? = null
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            if (row.optString("name") == name) found = row
        }
        val routine = found ?: return fail(result, "Routine '$name' not found.")
        val stepsArr = routine.optJSONArray("steps") ?: JSONArray()
        val steps = (0 until stepsArr.length()).mapNotNull { stepsArr.optString(it).takeIf(String::isNotBlank) }
        if (steps.isEmpty() || steps.size > MAX_STEPS) return fail(result, "Routine is empty or exceeds its safety limit.")
        if (!com.jarvis.assistant.automation.UiAvailability.await(c) { ticket == TeachTask.current() }) return fail(result,"Replay cancelled.")
        val approved = SecurityGate.approve(c, "Replay Smart Automation routine: $name", steps.joinToString(" -> ").take(300), true)
        if (!approved) return fail(result, "Routine replay was not approved.")

        val completed = ArrayList<String>()
        var expectedApp: String? = null
        for ((index, step) in steps.withIndex()) {
            val kind = step.substringBefore(":").lowercase(Locale.ROOT).trim()
            val arg = step.substringAfter(":", "").trim()
            if (kind != "wait" && !com.jarvis.assistant.automation.UiAvailability.await(c) { ticket == TeachTask.current() })
                return fail(result,"Replay cancelled before step ${index+1}.")
            if (kind !in setOf("wait","open") && expectedApp != null) {
                val root = JarvisAccessibilityService.instance?.getAppRootNode()
                val active = root?.packageName?.toString()
                root?.recycle()
                if (active != expectedApp) return fail(result,"App changed before step ${index+1}.")
            }
            val before = if (kind in setOf("open","wait")) null else {
                val svc = JarvisAccessibilityService.instance ?: return fail(result,"Enable Accessibility.")
                ReplayScreen.capture(svc,engine) ?: return fail(result,"Protected or unavailable screen.")
            }
            if (ticket != TeachTask.current()) return fail(result,"Cancelled.")
            val success = try {
                when (kind) {
                    "open" -> {
                        val pm = c.packageManager
                        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                        val matches = pm.queryIntentActivities(main, PackageManager.MATCH_ALL).filter {
                            it.loadLabel(pm).toString().equals(arg, true) || it.activityInfo.packageName.equals(arg, true)
                        }
                        val launch = if (matches.size == 1) pm.getLaunchIntentForPackage(matches[0].activityInfo.packageName) else null
                        if (launch == null) false else {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            if (!com.jarvis.assistant.util.ActivityLauncherHelper.startActivitySafely(c,launch))
                                return fail(result,"Cannot launch app.")
                            expectedApp = matches.single().activityInfo.packageName
                            var opened = false
                            for (attempt in 1..16) {
                                delay(200)
                                val root = JarvisAccessibilityService.instance?.getAppRootNode()
                                opened = root?.packageName?.toString() == expectedApp
                                root?.recycle()
                                if (opened) break
                            }
                            opened
                        }
                    }
                    "wait" -> {
                        val ms = (arg.toLongOrNull() ?: 700L).coerceIn(100L, 5_000L)
                        delay(ms)
                        true
                    }
                    "tap_text" -> {
                        if (PhoneUiPolicy.secret(arg)) false else PilotMode.tapExact(arg)
                    }
                    "type_text" -> {
                        val service = JarvisAccessibilityService.instance
                        val root = service?.getActiveRootNode()
                        val focused = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        val metadata = if (focused == null) "" else listOf(
                            focused.text, focused.contentDescription, focused.viewIdResourceName, focused.className
                        ).joinToString(" ")
                        focused != null && focused.isEditable && !focused.isPassword &&
                            !PhoneUiPolicy.secret(metadata) && !PhoneUiPolicy.secret(arg) &&
                            service?.typeText(arg) == true
                    }
                    "press" -> {
                        val service = JarvisAccessibilityService.instance
                        if (arg.equals("enter", true)) {
                            val root = service?.getActiveRootNode()
                            val focused = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                            focused?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true
                        } else service?.performSystemGesture(arg.lowercase(Locale.ROOT)) == true
                    }
                    "scroll" -> JarvisAccessibilityService.instance?.performSmartScroll(arg.lowercase(Locale.ROOT), "medium") == true
                    else -> false
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                false
            }
            if (!success) {
                result.put("success", false)
                result.put("completed_steps", JSONArray(completed))
                result.put("failed_step", index + 1)
                result.put("message", "Routine '$name' stopped at step ${index + 1} ('$step'). No later steps were run.")
                return
            }
            if (before != null) {
                var verified = false
                for (attempt in 1..8) {
                    delay(250)
                    if (ticket != TeachTask.current()) return fail(result,"Cancelled.")
                    if (!com.jarvis.assistant.automation.UiAvailability.await(c) { ticket == TeachTask.current() }) return fail(result,"Replay cancelled.")
                    val after = JarvisAccessibilityService.instance?.let { ReplayScreen.capture(it,engine) } ?: continue
                    verified = if (kind == "type_text") after.pkg == before.pkg &&
                        after.elements.any { it.isEditable && it.text.contains(arg) } && after != before
                    else after != before
                    if (verified) break
                }
                if (!verified) {
                    result.put("completed_steps", JSONArray(completed)).put("failed_step",index+1)
                    return fail(result,"Step ${index+1} could not be verified. No retry.")
                }
            }
            completed += step.substringBefore(":") + " completed"
            if (kind != "wait") delay(350L)
        }
        result.put("success", true)
        result.put("completed_steps", JSONArray(completed))
        result.put("message", "Routine '$name' replayed successfully (${completed.size} steps).")
    }

    private fun fail(result: JSONObject, message: String) {
        result.put("success", false).put("message", message)
    }
}
