package com.jarvis.assistant.routine

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import com.jarvis.assistant.ai.ChatNotifier
import java.util.Calendar

/** Sets one alarm per routine event (silent start / silent end / next reminder) and applies it when it fires. */
object RoutineScheduler {
    const val ACTION = "com.jarvis.assistant.ROUTINE_FIRE"
    private const val EXTRA_ID = "rid"
    private const val EXTRA_PART = "part"          // "start" | "end" | "remind"
    private const val PREFS = "jarvis_routine_state"

    private fun pi(c: Context, id: String, part: String): PendingIntent {
        val i = Intent(c, RoutineReceiver::class.java).setAction(ACTION).setData(Uri.parse("jarvis://routine/$id/$part"))
            .putExtra(EXTRA_ID, id).putExtra(EXTRA_PART, part)
        return PendingIntent.getBroadcast(c, (id + part).hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun setAlarm(c: Context, at: Long, p: PendingIntent) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        } catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p) }
    }

    fun cancel(c: Context, id: String) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (part in listOf("start", "end", "remind")) am.cancel(pi(c, id, part))
    }

    fun rescheduleAll(c: Context) = refresh(c, null)

    /** A single fired or edited rule must not cancel other alarms due in the same minute. */
    internal fun refresh(c: Context, changedId: String?) = synchronized(RoutineStore) {
        val app = c.applicationContext
        val now = System.currentTimeMillis()
        val list = RoutineStore.load(app)
        if (changedId != null) cancel(app, changedId)
        for (r in list) {
            if (changedId != null && changedId != r.id) continue
            if (changedId == null) cancel(app, r.id)
            if (!r.enabled || r.days.isEmpty()) continue
            if (r.kind == "silent") {
                nextDaily(r.days, r.start, now)?.let { setAlarm(app, it, pi(app, r.id, "start")) }
                nextDaily(allDaysAfter(r), r.end, now)?.let { setAlarm(app, it, pi(app, r.id, "end")) }
            } else {
                RoutineTiming.nextReminder(r, now)?.let { setAlarm(app, it, pi(app, r.id, "remind")) }
            }
        }
        reconcileSilent(app, RoutineTiming.activeSilent(list, now))
    }

    /** Days on which the end of the window falls: the same days, plus the next day when the window crosses midnight. */
    private fun allDaysAfter(r: Routine): Set<Int> =
        if (r.end <= r.start) r.days.map { if (it == 7) 1 else it + 1 }.toSet() else r.days

    private fun nextDaily(days: Set<Int>, minute: Int, after: Long): Long? {
        for (add in 0..7) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = after; add(Calendar.DAY_OF_YEAR, add)
                set(Calendar.HOUR_OF_DAY, minute / 60); set(Calendar.MINUTE, minute % 60); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            if (cal.timeInMillis > after && cal.get(Calendar.DAY_OF_WEEK) in days) return cal.timeInMillis
        }
        return null
    }

    // ------------------------------------------------------------------ applying
    private fun state(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hasPolicyAccess(c: Context): Boolean =
        (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).isNotificationPolicyAccessGranted

    /** Restore the saved baseline when a window ends, changes mode, or is disabled/deleted. */
    @Suppress("DEPRECATION")
    private fun reconcileSilent(c: Context, r: Routine?) {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val sp = state(c)
        try {
            if (sp.contains("active") && (r == null || sp.getString("mode", null) != r.mode)) {
                if (nm.isNotificationPolicyAccessGranted) nm.setInterruptionFilter(sp.getInt("filter", NotificationManager.INTERRUPTION_FILTER_ALL))
                am.ringerMode = sp.getInt("ringer", AudioManager.RINGER_MODE_NORMAL)
                sp.edit().remove("active").remove("ringer").remove("filter").remove("mode").apply()
            }
            if (r != null) {
                if (!sp.contains("active")) {
                    sp.edit().putString("active", r.id).putString("mode", r.mode).putInt("ringer", am.ringerMode)
                        .putInt("filter", if (nm.isNotificationPolicyAccessGranted) nm.currentInterruptionFilter else NotificationManager.INTERRUPTION_FILTER_ALL).apply()
                }
                when (r.mode) {
                    "vibrate" -> am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    "dnd" -> if (nm.isNotificationPolicyAccessGranted) nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY) else am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    else -> am.ringerMode = if (nm.isNotificationPolicyAccessGranted) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_VIBRATE
                }
            }
        } catch (e: SecurityException) { /* no policy access: user must allow it in the Routines screen */ }
    }

    fun fire(c: Context, id: String, part: String) {
        val app = c.applicationContext
        val r = RoutineStore.load(app).firstOrNull { it.id == id } ?: return
        if (!r.enabled) return
        if (part == "remind" && r.kind == "reminder") {
            try {
                ChatNotifier.show(app, r.name, r.message.ifBlank { r.name }, onlyInBackground = false)
            } finally {
                if (r.id.startsWith("once_")) RoutineStore.remove(app, r.id)
                else refresh(app, id)
            }
        } else if ((part == "start" || part == "end") && r.kind == "silent") {
            // Delayed alarms must respect the current window rather than replay a stale start.
            refresh(app, id)
        }
    }
}

class RoutineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RoutineScheduler.ACTION) return
        RoutineScheduler.fire(context, intent.getStringExtra("rid") ?: return, intent.getStringExtra("part") ?: return)
    }
}
