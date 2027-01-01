package com.jarvis.assistant.pinky

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.jarvis.assistant.ai.SecureStore
import com.jarvis.assistant.pro.ScheduleManager
import com.jarvis.assistant.pro.ScheduledItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

internal object PinkyWork {
    const val CONFIG = "pinky_local_v1"
    const val HISTORY = "pinky_history_v1"
    const val TAG = "ultron-pinky"
    fun config(c: Context): JSONObject? = SecureStore.get(c,CONFIG).takeIf { it.isNotBlank() }?.let { JSONObject(it) }
    fun packages(config: JSONObject): Map<String,String> {
        val obj = config.getJSONObject("apps")
        return obj.keys().asSequence().associateWith { obj.getString(it) }
    }

    // Bind at creation. Never redirect existing schedules after a settings change.
    fun bind(c: Context, task: String): String {
        val cfg = config(c) ?: return ""
        val targets = PinkyPlan.targets(task,packages(cfg))
        if (targets.isEmpty()) return ""
        return JSONObject().put("generation",cfg.getString("generation")).put("targets",JSONArray(targets)).toString()
    }

    @Synchronized fun record(c: Context, msg: String) {
        val stamp = java.text.SimpleDateFormat("dd MMM HH:mm",java.util.Locale.getDefault()).format(java.util.Date())
        val previous = SecureStore.get(c,HISTORY)
        SecureStore.put(c,HISTORY,("$stamp · $msg\n\n"+previous).take(5000))
    }

    fun enqueue(c: Context, item: ScheduledItem, manual: Boolean = false) {
        val id = if (manual) UUID.randomUUID().toString() else item.id + "_" + item.atMillis
        val due = if (manual) System.currentTimeMillis() else item.atMillis
        val payload = JSONObject().put("task",item.text).put("due",due).put("route",JSONObject(item.route))
        if (!SecureStore.put(c,"pinky_job_$id",payload.toString())) throw PinkyProblem("Cannot save scheduled task.")
        val work = OneTimeWorkRequestBuilder<PinkyWorker>().setInputData(workDataOf("job" to id))
            .apply { if (android.os.Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .addTag(TAG).addTag("pinky_item_"+item.id).build()
        WorkManager.getInstance(c).enqueueUniqueWork("pinky_$id",ExistingWorkPolicy.KEEP,work).result.get(10,TimeUnit.SECONDS)
    }

    @Synchronized fun claim(c: Context, id: String): Boolean {
        val prefs = c.getSharedPreferences("ultron_task_receipts",Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (prefs.contains(id)) return false
        val edit = prefs.edit()
        prefs.all.forEach { (k,v) -> if (v is Long && now-v > 7L*86400000L) edit.remove(k) }
        return edit.putLong(id,now).commit()
    }
}

class PinkyWorker(c: Context, params: WorkerParameters) : CoroutineWorker(c,params) {
    companion object { private val serial = kotlinx.coroutines.sync.Mutex() }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val c = applicationContext
        val id = inputData.getString("job") ?: return@withContext Result.failure()
        val slot = "pinky_job_$id"
        val raw = SecureStore.get(c,slot)
        if (raw.isEmpty()) return@withContext Result.failure()
        if (!serial.tryLock()) return@withContext Result.retry()
        var started = false
        var retry = false
        try {
            val work = JSONObject(raw)
            val route = work.getJSONObject("route")
            val cfg = PinkyWork.config(c) ?: throw PinkyProblem("Pinky disconnected.")
            val apps = route.getJSONArray("targets").let { a -> (0 until a.length()).map { a.getString(it) } }
            if (apps.isEmpty() || !PinkyWork.packages(cfg).keys.containsAll(apps)) throw PinkyProblem("App permissions changed.")
            fun checkRun() {
                if (isStopped || PinkyWork.config(c)?.optString("generation") != route.getString("generation"))
                    throw PinkyProblem("Setup changed. Reschedule this task.")
                if (System.currentTimeMillis()-work.getLong("due") !in -30000L..900000L)
                    throw PinkyProblem("Task expired. No late submission.")
            }
            checkRun()

            val report = withTimeout(420000L) {
                PinkyClient(cfg.getString("token")).use { client ->
                    val answer = PinkyPlan.execute(c,client,work.getString("task"),apps,cfg.optBoolean("readOnly",true)) {
                        checkRun()
                        if (!started && !PinkyWork.claim(c,id)) throw PinkyProblem("Interrupted task. Check its result before repeating.")
                        started = true
                    }
                    client.done = true
                    answer
                }
            }
            currentCoroutineContext().ensureActive()
            PinkyWork.record(c,report)
            ScheduleManager.notify(c,"ULTRON · Pinky","Screen result available in Schedule → Pinky.",id.hashCode())
            Result.success()
        } catch (e: Exception) {
            if (e is CancellationException && e !is TimeoutCancellationException) throw e
            if (!started && e is java.net.ConnectException && runAttemptCount < 3) {
                retry = true
                return@withContext Result.retry()
            }
            val reason = when (e) {
                is PinkyProblem -> e.message.orEmpty()
                is java.io.IOException -> "Check Pinky, local agents and Wireless debugging."
                else -> "Task incomplete (${e.javaClass.simpleName})."
            }
            PinkyWork.record(c,reason + if (started) " Check the app before repeating." else "")
            ScheduleManager.notify(c,"ULTRON · Pinky","Task incomplete. See Schedule → Pinky.",id.hashCode())
            Result.failure()
        } finally {
            serial.unlock()
            if (!retry) SecureStore.put(c,slot,"")
        }
    }
}
