package com.jarvis.assistant.pro

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

/** Explicit opt-in, OS-scheduled snapshots; no foreground service or UI launch. */
class QuantAlertJob : JobService() {
    private var running: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        if (!enabled(this) || !QuantProAccess.allowsPlugin(this,QuantProAccess.PLUGIN_ID) || !canNotify(this)) return false
        running = CoroutineScope(Dispatchers.Main).launch {
            try {
                val result = QuantMonitor.cycle(this@QuantAlertJob,10)
                if (enabled(this@QuantAlertJob) && canNotify(this@QuantAlertJob) &&
                    QuantProAccess.allowsPlugin(this@QuantAlertJob,QuantProAccess.PLUGIN_ID) && result.alerts.isNotEmpty()) {
                    val nm = getSystemService(NotificationManager::class.java)
                    nm.createNotificationChannel(NotificationChannel("quant_levels","Quant market snapshots",NotificationManager.IMPORTANCE_DEFAULT))
                    nm.notify(7412, Notification.Builder(this@QuantAlertJob,"quant_levels")
                        .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("QUANT · observed price levels")
                        .setContentText(result.alerts.first()).setStyle(Notification.BigTextStyle().bigText(result.alerts.take(5).joinToString("\n") + "\nSnapshot observations only; no trade executed."))
                        .setAutoCancel(true).build())
                }
                jobFinished(params,false)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { jobFinished(params,false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { running?.cancel(); running = null; return false }
    override fun onDestroy() { running?.cancel(); super.onDestroy() }
    companion object {
        private const val ID = 7412
        private fun prefs(c: Context) = c.getSharedPreferences("quant_alert_job",Context.MODE_PRIVATE)
        fun enabled(c: Context) = prefs(c).getBoolean("enabled",false)
        fun canNotify(c: Context): Boolean =
            (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
                c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        fun setEnabled(c: Context, value: Boolean): Boolean {
            val scheduler = c.getSystemService(JobScheduler::class.java)
            if (!value) { prefs(c).edit().putBoolean("enabled",false).apply(); scheduler.cancel(ID); return true }
            if (!QuantProAccess.allowsPlugin(c,QuantProAccess.PLUGIN_ID) || !canNotify(c)) return false
            val job = JobInfo.Builder(ID,ComponentName(c,QuantAlertJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15*60*1000L)
                .setPersisted(true).build()
            val ok = runCatching { scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
            prefs(c).edit().putBoolean("enabled",ok).apply()
            return ok
        }
    }
}
