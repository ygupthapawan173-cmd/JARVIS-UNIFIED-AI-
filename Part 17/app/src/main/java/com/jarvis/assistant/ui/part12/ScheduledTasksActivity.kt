package com.jarvis.assistant.ui.part12

import android.app.DatePickerDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import android.app.TimePickerDialog
import android.os.Bundle
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.pro.ScheduleManager
import com.jarvis.assistant.pro.ScheduleStore
import com.jarvis.assistant.pro.ScheduleDelivery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.jarvis.assistant.pro.ScheduleDirectory
import com.jarvis.assistant.pro.ScheduledTaskLauncher
import com.jarvis.assistant.util.ThemeManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Settings / Home > Schedule: tell Jarvis WHAT to do and WHEN. Any task (call, message, music, open an app ...) or a plain reminder. */
class ScheduledTasksActivity : AppCompatActivity() {

    private lateinit var col: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        col = UiKit.page(this, "Automation")
    }

    override fun onResume() { super.onResume(); render() }

    private fun render() {
        col.removeAllViews()
        val tabs = LinearLayout(this)
        tabs.addView(UiKit.chip(this, "Schedule", true) {})
        tabs.addView(UiKit.chip(this, "Routines", false) {
            startActivity(android.content.Intent(this, RoutinesActivity::class.java))
        })
        tabs.addView(UiKit.chip(this, "Task library", false) { taskLibrary() })
        col.addView(android.widget.HorizontalScrollView(this).apply { addView(tabs) })
        col.addView(UiKit.label(this, "Tasks waiting for unlock stay here. Tap Run to resume. Deleting a repeating schedule also removes its pending tasks.",12f, muted = true))
        col.addView(UiKit.button(this, "+ Schedule a task") { edit() })
        val fmt = SimpleDateFormat("EEE, d MMM yyyy  HH:mm", Locale.getDefault())
        val items = ScheduleDirectory.list(this)
        if (items.isEmpty()) col.addView(UiKit.label(this, "Nothing scheduled.", 13f, muted = true))
        for (entry in items) {
            val it = entry.item
            val pending = it.type == ScheduleDelivery.PENDING
            val c = UiKit.card(this)
            c.addView(UiKit.label(this, (if (pending || it.type == "task") "\u25B6 " else "\u23F0 ") + it.text, 15f, bold = true))
            c.addView(UiKit.label(this, fmt.format(Date(it.atMillis)) + (if (it.repeat != "none") "  \u00B7  repeats " + it.repeat else "") + "  \u00B7  " + (if (pending) "Pending" else if (it.type == "task") "Scheduled task" else "reminder"), 12f, muted = true))
            val row = LinearLayout(this)
            if (pending || it.type == "task") {
                val item = it
                row.addView(UiKit.chip(this, if (pending) "Run" else "Run now", true) {
                    if (launching) return@chip
                    launching = true
                    lifecycleScope.launch {
                        try {
                            val app = applicationContext
                            withContext(Dispatchers.IO) {
                                ScheduleStore.runNow(app, item)?.let { ScheduledTaskLauncher.offer(app, it) }
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.widget.Toast.makeText(this@ScheduledTasksActivity, "Could not launch task.", android.widget.Toast.LENGTH_SHORT).show()
                        } finally {
                            launching = false
                        }
                    }
                })
            }
            row.addView(UiKit.chip(this, "Delete", false) { ScheduleDirectory.cancel(this, entry); render() })
            c.addView(row)
            col.addView(c)
        }
    }

    private var launching = false
    private var replaying = false

    private fun taskLibrary() {
        val entries = mutableListOf<Pair<String, Boolean>>()
        com.jarvis.assistant.automation.accessibility.TeachTask.names(this).forEach { entries.add(it to true) }
        val manual = com.jarvis.assistant.pro.MacroStore.list(this)
        for (i in 0 until manual.length()) {
            val name = manual.optJSONObject(i)?.optString("name").orEmpty()
            if (name.isNotBlank()) entries.add(name to false)
        }
        val labels = entries.map { (name, taught) -> (if (taught) "Recorded · " else "Manual · ") + name }
        val dialog = AlertDialog.Builder(this).setTitle("Task library").setNegativeButton("Close", null)
        if (entries.isEmpty()) dialog.setMessage("No saved tasks. Use /teach followed by a task name to record one.")
        else dialog.setItems(labels.toTypedArray()) { _, i ->
            val (name, taught) = entries[i]
            if (replaying) return@setItems
            AlertDialog.Builder(this).setTitle(labels[i]).setNegativeButton("Cancel", null)
                .setPositiveButton("Replay") { _, _ ->
                    if (!replaying) lifecycleScope.launch {
                        replaying = true
                        val result = org.json.JSONObject()
                        try {
                            if (taught) com.jarvis.assistant.automation.accessibility.TeachTask.replay(this@ScheduledTasksActivity, name, result)
                            else com.jarvis.assistant.pro.MacroStore.run(this@ScheduledTasksActivity, name, result)
                            android.widget.Toast.makeText(this@ScheduledTasksActivity, result.optString("message", "No result reported"), android.widget.Toast.LENGTH_LONG).show()
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { android.widget.Toast.makeText(this@ScheduledTasksActivity, "Replay interrupted", android.widget.Toast.LENGTH_LONG).show() }
                        finally { replaying = false }
                    }
                }.show()
        }
        dialog.show()
    }

    private fun edit() {
        var kind = "task"; var repeat = "none"
        val cal = Calendar.getInstance().apply { add(Calendar.HOUR_OF_DAY, 1); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(UiKit.dp(this@ScheduledTasksActivity, 20), UiKit.dp(this@ScheduledTasksActivity, 8), UiKit.dp(this@ScheduledTasksActivity, 20), 0) }
        val scroll = android.widget.ScrollView(this).apply { addView(box) }
        val what = UiKit.input(this, "What should ULTRON do? e.g. Call Rahim").apply { setSingleLine(false); minLines = 2 }
        val fmt = SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.getDefault())
        fun redraw() {
            box.removeAllViews(); box.addView(what)
            val k = LinearLayout(this)
            k.addView(UiKit.chip(this, "Scheduled task", kind == "task") { kind = "task"; redraw() })
            k.addView(UiKit.chip(this, "Reminder only", kind == "reminder") { kind = "reminder"; redraw() })
            box.addView(k)
            box.addView(UiKit.button(this, "Date and time: " + fmt.format(cal.time)) {
                DatePickerDialog(this, { _, y, m, d ->
                    cal.set(y, m, d)
                    TimePickerDialog(this, { _, h, mi -> cal.set(Calendar.HOUR_OF_DAY, h); cal.set(Calendar.MINUTE, mi); redraw() }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show()
                }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
            })
            val r = LinearLayout(this)
            for ((v, t) in listOf("none" to "Once", "daily" to "Every day", "weekly" to "Every week")) r.addView(UiKit.chip(this, t, repeat == v) { repeat = v; redraw() })
            box.addView(r)
        }
        redraw()
        AlertDialog.Builder(this).setTitle("New scheduled task").setView(scroll)
            .setPositiveButton("Schedule") { _, _ ->
                val text = what.text.toString().trim()
                if (text.isEmpty()) return@setPositiveButton
                if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1)
                try {
                    ScheduleManager.create(this, kind, text, cal.timeInMillis, repeat)
                    com.jarvis.assistant.ai.ActivityLog.add(this, "Scheduled: " + text.take(60))
                } catch (e: RuntimeException) {
                    android.widget.Toast.makeText(this, "Alarm unavailable. Task was not scheduled.", android.widget.Toast.LENGTH_LONG).show()
                }
                render()
            }.setNegativeButton("Cancel", null).show()
    }
}
