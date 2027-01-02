package com.jarvis.assistant.pro

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.ai.ActivityLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

/** One reminder or scheduled task. type = "reminder" (notification) or "task"; "pending" holds a fired task awaiting dispatch. */
data class ScheduledItem(
    val id: String,
    val type: String,
    val text: String,
    val atMillis: Long,
    val repeat: String // none, daily or weekly
)

object ScheduleStore {
    // Old route grants were app-scoped and could be read-only. Never silently
    // transfer them to the general task launcher, including during boot/restore.
    internal fun decode(o: JSONObject): ScheduledItem = ScheduledItem(
        o.getString("id"),
        if (o.optString("route").isNotBlank()) "reminder" else o.optString("type", "reminder"),
        o.optString("text", ""), o.optLong("at", 0L), o.optString("repeat", "none")
    )

    @Synchronized
    internal fun retireRoutes(context: Context) {
        val store = prefs(context)
        val items = JSONArray(store.getString(KEY, "[]"))
        var changed = false
        for (i in 0 until items.length()) {
            val obj = items.getJSONObject(i)
            if (obj.has("route")) {
                obj.put("type", decode(obj).type)
                obj.remove("route")
                changed = true
            }
        }
        if (changed) check(store.edit().putString(KEY, items.toString()).commit())
    }

    private const val PREFS = "jarvis_schedule"
    private const val KEY = "items"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun load(context: Context): MutableList<ScheduledItem> {
        val out = ArrayList<ScheduledItem>()
        try {
            val arr = JSONArray(prefs(context).getString(KEY, "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(decode(o))
            }
        } catch (e: Exception) {
            Log.w("ScheduleStore", "load failed: " + e.message)
        }
        return out.sortedBy { it.atMillis }.toMutableList()
    }

    @Synchronized
    private fun save(context: Context, items: List<ScheduledItem>, durable: Boolean = false) {
        val arr = JSONArray()
        for (it in items) {
            arr.put(
                JSONObject().put("id", it.id).put("type", it.type).put("text", it.text)
                    .put("at", it.atMillis).put("repeat", it.repeat)
            )
        }
        val edit = prefs(context).edit().putString(KEY, arr.toString())
        if (durable) check(edit.commit()) { "Unable to persist schedule change" } else edit.apply()
    }

    // Commit the pending ticket and advance/remove the alarm together before dispatch.
    @Synchronized
    internal fun fire(context: Context, id: String, expected: Long?): ScheduledItem? {
        val items = load(context)
        val fire = ScheduleDelivery.fire(items, id, expected, System.currentTimeMillis()) ?: return null
        save(context, items, durable = true)
        fire.next?.let {
            try {
                ScheduleManager.schedule(context, it)
            } catch (e: RuntimeException) {
                Log.w("ScheduleStore", "Could not rearm repeat", e)
                ActivityLog.add(context, "Repeat saved but alarm could not be set. Check scheduled tasks.")
            }
        }
        return fire.due
    }

    @Synchronized
    internal fun claim(context: Context, id: String): ScheduledItem? {
        val items = load(context)
        val task = ScheduleDelivery.claim(items, id) ?: return null
        save(context, items, durable = true)
        return task
    }

    @Synchronized
    internal fun runNow(context: Context, item: ScheduledItem): ScheduledItem? {
        val items = load(context)
        if (item !in items) return null
        if (item.type == ScheduleDelivery.PENDING) return item
        if (item.type != "task") return null
        val pending = ScheduleDelivery.ticket(item.copy(atMillis = System.currentTimeMillis()))
        items.add(pending)
        save(context, items, durable = true)
        return pending
    }

    @Synchronized
    fun put(context: Context, item: ScheduledItem) {
        val items = load(context)
        items.removeAll { it.id == item.id }
        items.add(item)
        save(context, items, durable = item.type == ScheduleDelivery.PENDING)
    }

    @Synchronized
    fun remove(context: Context, id: String): Boolean {
        val items = load(context)
        val removed = items.filter { it.id == id || ScheduleDelivery.belongsTo(it, id) }
        if (removed.isEmpty()) return false
        items.removeAll(removed.toSet())
        save(context, items)
        for (item in removed) if (item.type == ScheduleDelivery.PENDING)
            ScheduledTaskLauncher.dismiss(context, item.id)
        return true
    }

    @Synchronized
    fun find(context: Context, id: String): ScheduledItem? = load(context).firstOrNull { it.id == id }
}

object ScheduleManager {
    const val ACTION_FIRE = "com.jarvis.assistant.SCHEDULE_FIRE"
    const val EXTRA_ID = "schedule_id"
    const val EXTRA_AT = "schedule_at"
    private const val CHANNEL_ID = "jarvis_reminders"

    fun create(context: Context, type: String, text: String, atMillis: Long, repeat: String): ScheduledItem {
        val cleanRepeat = if (repeat == "daily" || repeat == "weekly") repeat else "none"
        val item = ScheduledItem(UUID.randomUUID().toString().take(8), type, text, atMillis, cleanRepeat)
        synchronized(ScheduleStore) {
            ScheduleStore.put(context, item)
            try {
                schedule(context, item)
            } catch (e: RuntimeException) {
                ScheduleStore.remove(context, item.id)
                throw e
            }
        }
        return item
    }

    private fun pendingIntent(context: Context, id: String, at: Long? = null): PendingIntent {
        val intent = Intent(context, ScheduleReceiver::class.java).apply {
            action = ACTION_FIRE
            data = Uri.parse("jarvis://schedule/" + id)
            putExtra(EXTRA_ID, id)
            if (at != null) putExtra(EXTRA_AT, at)
        }
        return PendingIntent.getBroadcast(
            context, id.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun schedule(context: Context, item: ScheduledItem, triggerAt: Long = item.atMillis) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendingIntent(context, item.id, item.atMillis)
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        try {
            if (canExact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    fun cancel(context: Context, id: String) {
        ScheduleStore.remove(context, id)
        if (id.startsWith("due.")) return
        // Even if Android cannot cancel the alarm, the receiver will find no matching row.
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.cancel(pendingIntent(context, id))
        } catch (e: RuntimeException) {
            Log.w("ScheduleManager", "Alarm cancellation unavailable", e)
        }
    }

    /** Next time a repeating item should fire after "after". */
    fun nextOccurrence(item: ScheduledItem, after: Long): Long {
        if (item.repeat == "none") return item.atMillis
        val cal = Calendar.getInstance()
        cal.timeInMillis = item.atMillis
        val step = if (item.repeat == "weekly") Calendar.WEEK_OF_YEAR else Calendar.DAY_OF_YEAR
        while (cal.timeInMillis <= after) cal.add(step, 1)
        return cal.timeInMillis
    }

    /** After a reboot or an app update every saved item must be armed again. */
    fun rescheduleAll(context: Context) = synchronized(ScheduleStore) {
        val now = System.currentTimeMillis()
        for (item in ScheduleStore.load(context)) {
            if (item.type == ScheduleDelivery.PENDING) {
                ScheduledTaskLauncher.notifyPending(context, item)
            } else if (item.atMillis > now) {
                schedule(context, item)
            } else if (item.repeat != "none") {
                val next = item.copy(atMillis = nextOccurrence(item, now))
                ScheduleStore.put(context, next)
                schedule(context, next)
            } else {
                // Missed while the phone was off: fire shortly instead of silently dropping it.
                schedule(context, item, triggerAt = now + 4000L)
            }
        }
    }

    fun notify(context: Context, title: String, body: String, notificationId: Int) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "ULTRON reminders", NotificationManager.IMPORTANCE_HIGH)
                )
            }
            val open = PendingIntent.getActivity(
                context, 0, Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_mic_jarvis)
                .setContentTitle(title)
                .setContentText(body.lineSequence().firstOrNull().orEmpty().take(120))
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setContentIntent(open)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            if (Build.VERSION.SDK_INT < 33 ||
                androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                NotificationManagerCompat.from(context).notify(notificationId, n)
            }
        } catch (e: Exception) {
            Log.w("ScheduleManager", "notify failed: " + e.message)
        }
    }
}

object ScheduleRunner {
    fun run(context: Context, id: String, expected: Long?) {
        val item = ScheduleStore.fire(context, id, expected) ?: return
        if (item.type == ScheduleDelivery.PENDING) {
            ScheduledTaskLauncher.offer(context, item)
        } else {
            ScheduleManager.notify(context, "Reminder", item.text, item.id.hashCode())
        }
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ScheduleManager.ACTION_FIRE) return
        val expected = if (intent.hasExtra(ScheduleManager.EXTRA_AT)) intent.getLongExtra(ScheduleManager.EXTRA_AT, -1L) else null
        val id = intent.getStringExtra(ScheduleManager.EXTRA_ID) ?: return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ScheduleRunner.run(app, id, expected)
            } catch (e: Exception) {
                Log.w("ScheduleReceiver", "run failed: " + e.message)
            } finally {
                pending.finish()
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val app = context.applicationContext
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    ScheduleManager.rescheduleAll(app)
                    com.jarvis.assistant.routine.RoutineScheduler.rescheduleAll(app)
                } catch (e: Exception) {
                    Log.w("BootReceiver", "Could not restore alarms", e)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
