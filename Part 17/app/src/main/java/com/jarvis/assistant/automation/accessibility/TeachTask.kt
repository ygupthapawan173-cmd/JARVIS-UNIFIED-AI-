package com.jarvis.assistant.automation.accessibility

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import com.jarvis.assistant.automation.UiAvailability
import com.jarvis.assistant.security.SecurityGate
import com.jarvis.assistant.vision.ReplayScreen
import com.jarvis.assistant.vision.UiGroundingEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import org.json.JSONArray
import org.json.JSONObject

/** Explicit, visible, single-app lessons. Store button identifiers, never input events or screenshots. */
internal object TeachTask {
    const val MAX = 60
    private const val STORE = "ultron_lessons_v1"
    val mutex = Mutex()
    val recording get() = bar != null
    private val generation = java.util.concurrent.atomic.AtomicLong()
    fun current() = generation.get()
    fun stopAll() {
        generation.incrementAndGet()
        UiAvailability.signalChange()
        handler.post { close("Lesson cancelled") }
    }
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private val expiry = Runnable { close("Lesson timed out") }
    @Volatile private var bar: LinearLayout? = null
    private var start: Button? = null
    private var service: JarvisAccessibilityService? = null
    private var name = ""
    private var pkg = ""
    private var steps = JSONArray()
    private fun prefs(c: Context) = c.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    fun key(raw: String) = raw.trim().lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"), " ")
    fun names(c: Context) = prefs(c).all.keys.sorted()
    fun exists(c: Context, raw: String) = prefs(c).contains(key(raw))
    fun remove(c: Context, raw: String) = prefs(c).edit().remove(key(raw)).apply()

    suspend fun begin(raw: String): String = withContext(Dispatchers.Main) {
        val svc = JarvisAccessibilityService.instance ?: return@withContext "Enable ULTRON Accessibility first."
        val label = key(raw)
        if (label.length !in 2..60) return@withContext "Choose a task name of 2–60 characters."
        if (bar != null || mutex.isLocked) return@withContext "A lesson is already active."
        if (!UiAvailability.ready(svc)) return@withContext "Unlock the phone first."
        if (exists(svc, label)) return@withContext "Delete the existing lesson or use a new name."
        val view = LinearLayout(svc)
        view.setBackgroundColor(0xff15161c.toInt())
        fun button(title: String, action: () -> Unit) = Button(svc).apply {
            text = title
            textSize = 12f
            isAllCaps = false
            minWidth = 0
            setOnClickListener { action() }
            view.addView(this)
        }
        start = button("Record") {
            if (pkg.isEmpty()) {
                val root = svc.getAppRootNode()
                val app = root?.packageName?.toString().orEmpty()
                root?.recycle()
                if (!UiAvailability.ready(svc) || app == svc.packageName || ReplayScreen.restrictedPackage(app) ||
                    svc.packageManager.getLaunchIntentForPackage(app) == null) {
                    Toast.makeText(svc, "Open the target app first", Toast.LENGTH_SHORT).show()
                } else {
                    pkg = app
                    start?.text = "Done 0"
                }
            } else if (steps.length() == 0) close("No taps recorded")
            else {
                prefs(svc).edit().putString(name, JSONObject().put("pkg",pkg).put("steps",steps).toString()).apply()
                close("Saved $name · ${steps.length()} steps")
            }
        }
        fun manual(action: String) {
            if (pkg.isEmpty() || !UiAvailability.ready(svc)) return
            val root = svc.getAppRootNode() ?: return
            val same = root.packageName?.toString() == pkg
            root.recycle()
            if (!same || steps.length() >= MAX) return
            val ok = if (action == "back") svc.performSystemGesture("back") else svc.performSmartScroll(action,"medium")
            if (ok) append(JSONObject().put("action",action))
        }
        button("↓") { manual("down") }
        button("↑") { manual("up") }
        button("Back") { manual("back") }
        button("Cancel") { close("Lesson cancelled") }
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        }
        val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try { wm.addView(view, lp) } catch (_: Exception) {
            start = null
            return@withContext "Cannot show the lesson controls."
        }
        try {
            val config = requireNotNull(svc.serviceInfo)
            config.eventTypes = config.eventTypes or AccessibilityEvent.TYPE_VIEW_CLICKED
            svc.serviceInfo = config
        } catch (_: Exception) {
            runCatching { wm.removeView(view) }
            start = null
            return@withContext "Cannot enable lesson events."
        }
        service = svc
        name = label
        bar = view
        handler.postDelayed(expiry, 300_000)
        "Open the target app at its start page. Tap Record, demonstrate taps, use the arrows or Back, then Done."
    }

    private fun append(step: JSONObject) {
        if (steps.length() >= MAX) return
        steps.put(step)
        start?.text = "Done " + steps.length()
    }

    fun note(svc: JarvisAccessibilityService, e: AccessibilityEvent) {
        if (svc !== service || pkg.isEmpty() || e.eventType != AccessibilityEvent.TYPE_VIEW_CLICKED ||
            e.packageName?.toString() != pkg || !UiAvailability.ready(svc)) return
        val n = e.source ?: return
        try {
            if (n.privateField() || n.isEditable || n.isPassword) return
            val id = n.viewIdResourceName.orEmpty()
            val label = (n.text?.toString()?.ifBlank { null } ?: n.contentDescription?.toString()).orEmpty().trim()
            if (label.isBlank() || label.length > 96 || PhoneUiPolicy.secret(label) ||
                ReplayScreen.risky(label) || SecurityGate.isDestructive(label) ||
                Regex("""\d{4,}|@""").containsMatchIn(label)) {
                close("Unsupported or sensitive control. Lesson discarded.")
                return
            }
            append(JSONObject().put("action","tap").put("label", label).put("id",id))
        } finally { n.recycle() }
    }

    fun close(message: String = "") {
        val svc = service ?: return
        handler.removeCallbacks(expiry)
        runCatching {
            val config = requireNotNull(svc.serviceInfo)
            config.eventTypes = config.eventTypes and AccessibilityEvent.TYPE_VIEW_CLICKED.inv()
            svc.serviceInfo = config
        }
        bar?.let { runCatching { (svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) } }
        service = null
        bar = null
        start = null
        name = ""
        pkg = ""
        steps = JSONArray()
        if (message.isNotBlank()) Toast.makeText(svc, message, Toast.LENGTH_SHORT).show()
    }

    suspend fun replay(c: Context, raw: String, result: JSONObject) {
        fun stop(reason: String) { result.put("success", false).put("message", reason) }
        val ticket = current()
        if (!mutex.tryLock()) return stop("Another lesson is running.")
        try {
            if (bar != null) return stop("Finish recording first.")
            val svc = JarvisAccessibilityService.instance ?: return stop("Enable Accessibility.")
            val saved = JSONObject(prefs(c).getString(key(raw), null) ?: return stop("Task not found."))
            val app = saved.getString("pkg")
            val actions = saved.getJSONArray("steps")
            if (ReplayScreen.restrictedPackage(app) || actions.length() !in 1..MAX) return stop("Invalid task.")
            if (!UiAvailability.await(c) { ticket == current() } || !SecurityGate.approve(c, "Run $raw", "$app · ${actions.length()} steps", true))
                return stop("Task cancelled.")
            val intent = c.packageManager.getLaunchIntentForPackage(app) ?: return stop("App unavailable.")
            if (ticket != current()) return stop("Cancelled.")
            if (!UiAvailability.ready(c)) return stop("Phone locked.")
            if (!com.jarvis.assistant.util.ActivityLauncherHelper.startActivitySafely(c,intent))
                return stop("Cannot launch app.")
            val engine = UiGroundingEngine()
            delay(850)
            for (i in 0 until actions.length()) {
                val step = actions.getJSONObject(i)
                if (!UiAvailability.await(c) { ticket == current() }) return stop("Replay cancelled.")
                val before = ReplayScreen.capture(svc,engine)
                if (before == null || before.pkg != app) return stop("Step ${i+1}: check the target app.")
                val action = step.getString("action")
                if (!UiAvailability.ready(c) || before != ReplayScreen.capture(svc,engine))
                    return stop("The screen changed. No tap sent.")
                if (ticket != current()) return stop("Cancelled.")
                val ok = when (action) {
                    "back" -> svc.performSystemGesture("back")
                    "up", "down" -> svc.performSmartScroll(action,"medium")
                    "tap" -> {
                        val label = step.getString("label")
                        val id = step.optString("id")
                        val target = before.elements.singleOrNull {
                            (it.isClickable || it.isCheckable) && !it.isEditable &&
                            (id.isEmpty() || it.viewId == id) && com.jarvis.assistant.ultron.UltronPolicy.sameLabel(it.primaryLabel,label)
                        } ?: return stop("Step ${i+1}: missing or ambiguous button.")
                        if (ReplayScreen.risky(label) || SecurityGate.isDestructive(label))
                            return stop("Sensitive control.")
                        svc.performClickAtRect(target.bounds)
                    }
                    else -> false
                }
                if (!ok) return stop("Step ${i+1} was not dispatched.")
                var changed = false
                for (check in 1..8) {
                    delay(250)
                    if (!UiAvailability.await(c) { ticket == current() }) return stop("Replay cancelled.")
                    val now = ReplayScreen.capture(svc,engine)
                    if (now != null && now.pkg == app && now != before) { changed = true; break }
                }
                if (!changed) return stop("Step ${i+1} could not be verified. No repeat.")
                delay(250)
            }
            result.put("success",true).put("message","Replayed ${actions.length()} steps for $raw.")
        } finally { mutex.unlock() }
    }
}
