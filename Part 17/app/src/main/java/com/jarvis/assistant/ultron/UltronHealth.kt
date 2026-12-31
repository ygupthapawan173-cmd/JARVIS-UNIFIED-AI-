package com.jarvis.assistant.ultron

import android.content.Context
import android.os.SystemClock
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Build
import com.jarvis.assistant.automation.UiAvailability
import com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService
import com.jarvis.assistant.automation.features.NotificationStore
import com.jarvis.assistant.google.GoogleSession
import com.jarvis.assistant.evolution.Evolution
import com.jarvis.assistant.evolution.Outcome

internal object UltronHealth {
    private var launch = 0L
    private var startup: Long? = null
    private var wake = 0L
    private val samples = ArrayDeque<Long>()
    @Synchronized fun starting() { launch = SystemClock.elapsedRealtime() }
    @Synchronized fun resumed() {
        if (startup == null && launch > 0) startup = SystemClock.elapsedRealtime() - launch
    }
    @Synchronized fun detected() { wake = SystemClock.elapsedRealtime() }
    @Synchronized fun playback() {
        if (wake == 0L) return
        val ms = SystemClock.elapsedRealtime() - wake
        wake = 0L
        if (ms in 1L..15000L) {
            if (samples.size >= 64) samples.removeFirst()
            samples.addLast(ms)
        }
    }
    @Synchronized private fun timing(): String {
        val copy = samples.toList()
        return "First resume ${startup ?: "–"} ms · wake to playback n=${copy.size} p50=${UltronPolicy.percentile(copy,50) ?: "–"} p95=${UltronPolicy.percentile(copy,95) ?: "–"} ms"
    }
    fun report(c: Context): String {
        val pm = c.getSystemService(PowerManager::class.java)
        val level = c.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val rt = Runtime.getRuntime()
        val google = if (GoogleSession.connected(c) && GoogleSession.expiry(c) <= 0L) "expiry unknown" else if (GoogleSession.connected(c)) "token valid for ${(GoogleSession.expiry(c)-System.currentTimeMillis())/60000} min" else "sign-in required"
        fun available(id: String) = c.packageManager.getLaunchIntentForPackage(id) != null
        return listOf(
            "Android ${Build.VERSION.RELEASE} · SDK ${Build.VERSION.SDK_INT} · UI ready ${UiAvailability.ready(c)}",
            "Accessibility ${JarvisAccessibilityService.instance != null} · mic permission ${c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)==0}",
            "Battery ${level?.takeIf { it in 0..100 } ?: "–"}% · saver ${pm?.isPowerSaveMode} · unrestricted ${pm?.isIgnoringBatteryOptimizations(c.packageName)}",
            "Heap ${(rt.totalMemory()-rt.freeMemory())/1048576}/${rt.maxMemory()/1048576} MiB · disk free ${c.filesDir.usableSpace/1048576} MiB",
            timing(), "Google $google",
            "Launchable · WhatsApp ${available("com.whatsapp") || available("com.whatsapp.w4b")} · YouTube ${available("com.google.android.youtube")}",
            com.jarvis.assistant.automation.appfunctions.AppFunctionsStatus.report(c)
        ).joinToString("\n")
    }
    fun advice(c: Context): String {
        val groups = Evolution.history(c).groupBy { it.area }
        val lines = groups.entries.sortedByDescending { it.value.size }.take(4).map { (area,events) ->
            val bad = events.count { it.outcome != Outcome.OK }
            val tip = when {
                bad >= 2 -> when (area.name) {
                    "VOICE" -> "/wake status"
                    "VISION","DEVICE" -> "/health"
                    "PLAN" -> "/plan"
                    else -> "/connections"
                }
                events.size >= 3 && area.name in setOf("VISION","DEVICE") -> "/teach <name>"
                else -> ""
            }
            "${area.title} · ${events.size} attempts · $bad issues $tip"
        }
        return lines.joinToString("\n").ifBlank { "No recent activity." }
    }
    fun digest(filter: String): String = NotificationStore.recent(20,filter)
        .groupingBy { it.app }.eachCount().entries.sortedByDescending { it.value }
        .joinToString("\n") { "${it.key} · ${it.value}" }.ifBlank { "No recent notifications." }
}
