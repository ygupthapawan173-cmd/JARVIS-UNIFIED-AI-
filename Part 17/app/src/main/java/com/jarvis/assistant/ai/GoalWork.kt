package com.jarvis.assistant.ai

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import androidx.work.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Single explicit, read-only job. Only WorkManager's UUID is public to the scheduler.
 * No screen actions, account reads, writes or approvals are replayed in the background.
 */
internal object GoalWork {
    private const val KEY = "job"
    private const val TTL = 24 * 60 * 60 * 1000L
    private var store: SharedPreferences? = null

    @Synchronized private fun vault(c: Context): SharedPreferences {
        store?.let { return it }
        val app = c.applicationContext
        val key = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedSharedPreferences.create(app, "jarvis_secure_goal", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM).also { store = it }
    }

    internal fun active(row: JSONObject?, now: Long): Boolean = row != null &&
        row.optString("state") in setOf("QUEUED","RUNNING","RETRY") &&
        now - row.optLong("started") in 0L..TTL

    @Synchronized fun read(c: Context): JSONObject? = vault(c).getString(KEY, null)?.let { JSONObject(it) }

    @Synchronized fun save(c: Context, row: JSONObject) {
        val current = read(c)
        if (!active(current, System.currentTimeMillis()) || current?.optString("id") != row.getString("id"))
            throw CancellationException("Task cancelled, superseded or expired")
        check(vault(c).edit().putString(KEY, row.toString()).commit())
    }

    suspend fun command(c: Context, action: String, goal: String = ""): Pair<Boolean,String> = withContext(Dispatchers.IO) {
        try {
            synchronized(this@GoalWork) {
                val old = read(c)
                val wm = WorkManager.getInstance(c)
                val now = System.currentTimeMillis()
                val live = active(old, now)
                when (action) {
                    "start" -> {
                        if (goal.trim().length !in 1..3000) return@synchronized false to "Use /background <research question>"
                        if (live) return@synchronized false to "A task is already active. Use /jobs or /stopgoal."
                        val request = OneTimeWorkRequestBuilder<GoalWorker>()
                            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED)
                                .setRequiresBatteryNotLow(true).build())
                            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
                        val row = JSONObject().put("id",request.id.toString()).put("goal",goal.trim())
                            .put("state","QUEUED").put("started",now)
                        check(vault(c).edit().putString(KEY,row.toString()).commit())
                        try {
                            wm.enqueue(request).result.get()
                        } catch (e: Exception) {
                            vault(c).edit().putString(KEY,old?.toString()).commit()
                            throw e
                        }
                        true to "Queued read-only research. Use /jobs for progress or /stopgoal to cancel."
                    }
                    "stop" -> {
                        if (old == null) return@synchronized false to "No saved task."
                        check(vault(c).edit().remove(KEY).commit())
                        if (live) wm.cancelWorkById(UUID.fromString(old.getString("id")))
                        true to if (live) "Cancellation requested. Saved task cleared." else "Saved result cleared."
                    }
                    else -> {
                        if (old == null) return@synchronized true to "No saved task."
                        val state = old.getString("state")
                        if (state in setOf("QUEUED","RUNNING","RETRY")) {
                            val info = wm.getWorkInfoById(UUID.fromString(old.getString("id"))).get()
                            if (!live || info == null || info.state.isFinished) {
                                vault(c).edit().remove(KEY).commit()
                                return@synchronized false to "Task expired or interrupted. Start a new /background request."
                            }
                        }
                        val count = old.optInt("completed",old.keys().asSequence().count { it.startsWith("step") })
                        (state !in setOf("FAILED","CANCELLED","PARTIAL")) to ("$state · $count saved steps\n" + old.optString("answer")).trim()
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { false to "Background task unavailable. Check storage and Android Keystore." }
    }
}

class GoalWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (com.jarvis.assistant.updates.StartupGuard.recovering) return@withContext Result.retry()
        try {
            val row = GoalWork.read(applicationContext) ?: return@withContext Result.success()
            if (row.optString("id") != id.toString() || !GoalWork.active(row,System.currentTimeMillis()))
                return@withContext Result.success()
            row.put("state","RUNNING")
            GoalWork.save(applicationContext, row)
            val output = GoalEngine.execute(applicationContext, row.getString("goal"), checkpoint = row) {
                ensureActive()
                GoalWork.save(applicationContext, it)
            }
            ensureActive()
            if (output.status != GoalEngine.Status.COMPLETED && runAttemptCount < 2 &&
                !com.jarvis.assistant.pro.OfflineAssistant.isOnline(applicationContext)) {
                GoalWork.save(applicationContext, row.put("state","RETRY"))
                return@withContext Result.retry()
            }
            val result = JSONObject().put("id",id.toString()).put("state",output.status.name)
                .put("answer",output.text.take(8000)).put("completed",row.keys().asSequence().count { it.startsWith("step") })
            GoalWork.save(applicationContext, result)
            runCatching { ChatNotifier.show(applicationContext, "ULTRON", "Research · ${output.status.name}. Open /jobs to view.") }
            Result.success()
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { if (runAttemptCount < 2) Result.retry() else Result.failure() }
    }
}
