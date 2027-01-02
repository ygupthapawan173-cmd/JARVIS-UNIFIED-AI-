package com.jarvis.assistant.pro

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.first
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.ai.ActivityLog
import com.jarvis.assistant.ai.AiClient
import com.jarvis.assistant.ai.AiMessage
import com.jarvis.assistant.ai.AiProvider
import com.jarvis.assistant.ai.AiSettings
import com.jarvis.assistant.ai.ChatNotifier
import com.jarvis.assistant.automation.UiAvailability
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.ui.part12.AppLock
import com.jarvis.assistant.updates.StartupGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Only a stored occurrence can be dispatched. Intent text is never a command. */
internal object ScheduledTaskLauncher {
    private const val EXTRA_TICKET = "scheduled_ticket"
    private const val CHANNEL = "jarvis_scheduled_tasks"
    private val dispatch = Mutex()
    private val waiting = linkedSetOf<String>()

    private fun intent(c: Context, id: String) = Intent(c, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .setAction("${c.packageName}.RUN.$id").putExtra(EXTRA_TICKET, id)

    // Never keep a microphone, wake lock or polling loop alive while waiting for the user.
    // If the process dies, the notification and Schedule screen still use the same ticket.
    fun watchUnlock(app: JarvisApp) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                UiAvailability.signalChange()
                if (intent.action != Intent.ACTION_USER_PRESENT || synchronized(waiting) { waiting.isEmpty() }) return
                app.appScope.launch(Dispatchers.IO) {
                    delay(400)
                    if (!UiAvailability.ready(app)) return@launch
                    val ids = synchronized(waiting) { waiting.toList().also { waiting.clear() } }
                    for (id in ids) {
                        if (ScheduleStore.find(app, id)?.type == ScheduleDelivery.PENDING) {
                            openTicket(app, id)
                        }
                    }
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT).apply { addAction(Intent.ACTION_SCREEN_ON) }
        try {
            ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (e: RuntimeException) {
            Log.w("ScheduledTask", "Unlock listener unavailable. Use the notification or Schedule.", e)
        }
    }

    fun offer(c: Context, task: ScheduledItem) {
        if (task.type != ScheduleDelivery.PENDING) return
        notifyPending(c, task)
        ActivityLog.add(c, "Scheduled task pending: " + task.text.take(80))
        if (StartupGuard.recovering) return
        if (!UiAvailability.ready(c)) {
            synchronized(waiting) { waiting.add(task.id) }
            ActivityLog.add(c, "Task pending unlock: " + task.text.take(80))
            // Unlock may have occurred between the readiness check and registration.
            if (!UiAvailability.ready(c)) return
        }
        openTicket(c, task.id)
    }

    private fun openTicket(c: Context, id: String) {
        try {
            c.applicationContext.startActivity(intent(c, id))
        } catch (e: RuntimeException) {
            Log.w("ScheduledTask", "Open deferred", e)
            ActivityLog.add(c, "Task pending. Open Schedule to run it.")
        }
    }

    fun notifyPending(c: Context, task: ScheduledItem) {
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Scheduled tasks", NotificationManager.IMPORTANCE_HIGH))
            if (!nm.areNotificationsEnabled() || nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
                ActivityLog.add(c, "Task pending in Schedule. Notifications are disabled.")
                return
            }
            val pi = PendingIntent.getActivity(c, 0, intent(c, task.id), PendingIntent.FLAG_IMMUTABLE)
            val hide = AppLock.privacyMode(c) || AppLock.enabled(c)
            val n = NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mic_jarvis)
                .setContentTitle("Scheduled task pending")
                .setContentText(if (hide) "Open ULTRON to review" else task.text.take(120))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(pi).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify(task.id, 1, n)
        } catch (e: RuntimeException) {
            Log.w("ScheduledTask", "Notification unavailable", e)
            ActivityLog.add(c, "Task pending in Schedule. Notification unavailable.")
        }
    }

    fun dismiss(c: Context, id: String) {
        synchronized(waiting) { waiting.remove(id) }
        runCatching { (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id, 1) }
    }

    private fun ready(activity: MainActivity) =
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            !activity.isFinishing && AppLock.cover(activity) == null && UiAvailability.ready(activity)

    /** Called after onStart has installed any app-lock cover. */
    fun onResumed(activity: MainActivity) {
        if (StartupGuard.recovering) return
        val intent = activity.intent ?: return
        val id = intent.getStringExtra(EXTRA_TICKET) ?: return
        intent.removeExtra(EXTRA_TICKET)
        if (!id.startsWith("due.") || id.length > 100) return
        AppLock.afterUnlock(activity) { dispatchTicket(activity, id) }
    }

    private fun dispatchTicket(activity: MainActivity, id: String) {
        val app = activity.application as JarvisApp
        activity.lifecycleScope.launch {
            try {
                activity.lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
                dispatch.withLock {
                    val item = withContext(Dispatchers.IO) { ScheduleStore.find(app, id) }
                    if (item?.type != ScheduleDelivery.PENDING) return@withLock
                    if (!ready(activity)) {
                        if (!UiAvailability.ready(app)) synchronized(waiting) { waiting.add(id) }
                        return@withLock
                    }
                    if (withContext(Dispatchers.IO) { AiSettings.key(app, AiProvider.GEMINI).isBlank() }) {
                        ActivityLog.add(app, "Task pending. Add a Gemini key, then run from Schedule.")
                        return@withLock
                    }
                    if (!ready(activity)) return@withLock
                    val live = prepareSession(activity)
                    if (!ready(activity)) {
                        if (!UiAvailability.ready(app)) synchronized(waiting) { waiting.add(id) }
                        return@withLock
                    }
                    // Once claimed, finish the handoff even if activity recreation cancels its scope.
                    withContext(NonCancellable) {
                        val claimed = withContext(Dispatchers.IO) { ScheduleStore.claim(app, id) }
                            ?: return@withContext
                        dismiss(app, id)
                        val canSend = ready(activity)
                        if (canSend && live && queueLive(app, claimed.text)) return@withContext
                        val retry = ScheduleDelivery.retry(claimed)
                        withContext(Dispatchers.IO) { ScheduleStore.put(app, retry) }
                        if (!canSend) {
                            notifyPending(app, retry)
                            if (!UiAvailability.ready(app)) synchronized(waiting) { waiting.add(retry.id) }
                        } else {
                            textOnly(app, claimed.text)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ScheduledTask", "Dispatch failed", e)
                ActivityLog.add(app, "Task dispatch failed. Check the result before retrying.")
            }
        }
    }

    private suspend fun prepareSession(activity: MainActivity): Boolean {
        if (!JarvisConversationService.isServiceRunning() || !JarvisConversationService.isSessionOn.value) {
            try {
                ContextCompat.startForegroundService(activity, Intent(activity, JarvisConversationService::class.java)
                    .setAction(JarvisConversationService.ACTION_START_CONVERSATION))
            } catch (e: RuntimeException) {
                Log.w("ScheduledTask", "Voice session unavailable", e)
                return false
            }
        }
        return withTimeoutOrNull(25_000L) {
            while (!JarvisConversationService.isSessionReady() && ready(activity)) delay(200)
            JarvisConversationService.isSessionReady()
        } == true
    }

    private fun queueLive(app: JarvisApp, task: String): Boolean {
        val prompt = "[SCHEDULED TASK - the time has come. Do it now using your tools, then tell me in one short sentence what you did.] " + task
        if (!JarvisConversationService.sendTextMessage(prompt)) return false
        ActivityLog.add(app, "Task queued for Live. Completion unverified: " + task.take(80))
        return true
    }

    private fun textOnly(app: JarvisApp, task: String) {
        ActivityLog.add(app, "No device action. Retry in Schedule: " + task.take(80))
        app.appScope.launch {
            try {
                val r = AiClient.chat(app, "You are ULTRON. Text only. No device action was performed. Answer or explain briefly. Never claim you performed an action.", listOf(AiMessage("user", task)))
                if (!r.ok) ActivityLog.add(app, "Scheduled text response failed.")
                ChatNotifier.show(app, "Text only · retry in Schedule", r.text ?: r.error ?: "No answer.", onlyInBackground = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ActivityLog.add(app, "Scheduled text response failed.")
            }
        }
    }
}
