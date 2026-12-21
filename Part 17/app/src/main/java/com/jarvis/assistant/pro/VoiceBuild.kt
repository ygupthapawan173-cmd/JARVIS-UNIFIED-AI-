package com.jarvis.assistant.pro

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.jarvis.assistant.ai.CodingEngine
import com.jarvis.assistant.ui.part12.PluginBuilderActivity
import com.jarvis.assistant.updates.SecureApkUpdater
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** WorkManager holds an opaque work ID. Source, prompt and checkpoints stay in the encrypted native vault. */
internal object VoiceBuild {
    const val HANDLED = "voice_build_queued"
    const val CHANNEL = "jarvis_build"
    const val NOTICE = 7210
    val revision = MutableStateFlow(0L)
    private val active = setOf("prepare","test","wait","repair","promote","confirm","release")
    fun running(state: JSONObject?) = state != null && state.optString("stage") in active
    fun unlocked(c: Context) = !(c.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceLocked
    fun read(c: Context) = NativeCandidate.buildSnapshot(c)?.let { JSONObject(it) }
    fun owns(current: JSONObject?, work: String) = running(current) && current?.optString("id") == work
    fun allowPalette(enabled: Boolean, request: String) = enabled && listOf(
        "test only","only test","do not","don't","without push","no push","no release","చేయకు","చెయ్యకు","వద్దు","మాత్రమే"
    ).none { request.contains(it,true) }
    fun canInstall(ready: Boolean, resumed: Boolean, unlocked: Boolean) = ready && resumed && unlocked

    fun decode(raw: String): NativeCandidate.Draft {
        val root = JSONObject(raw)
        val rows = root.getJSONArray("edits")
        val edits = (0 until rows.length()).map {
            val row = rows.getJSONObject(it)
            NativeCandidate.Edit(row.getString("path"),row.getString("sha256"),row.getString("before"),row.getString("after"))
        }
        return NativeCandidate.Draft(root.getString("base"),edits,raw,NativeCandidate.sha(raw).take(16))
            .also { NativeCandidate.validateDraft(it) }
    }
    fun release(state: JSONObject) = NativeCandidate.Promotion(state.getString("commit"),state.getString("tag"),true)

    private fun write(c: Context, state: JSONObject) {
        NativeCandidate.writeBuildSnapshot(c,state.toString())
        revision.value += 1
    }
    @Synchronized fun checkpoint(c: Context, state: JSONObject, stage: String, label: String) {
        if (!owns(read(c),state.getString("id"))) throw CancellationException("Superseded build")
        if (state.optString("stage") != stage) state.put("since",System.currentTimeMillis())
        write(c,state.put("stage",stage).put("label",label))
    }

    @Synchronized fun stop(c: Context) {
        val state = read(c) ?: return
        if (!running(state)) return
        checkpoint(c,state,"stopped","Local work stopped. Check GitHub for submitted runs.")
        WorkManager.getInstance(c).cancelWorkById(UUID.fromString(state.getString("id")))
    }

    @Synchronized private fun enqueue(c: Context, state: JSONObject): Boolean {
        val last = read(c)
        if (running(last)) return false
        val work = OneTimeWorkRequestBuilder<VoiceBuildWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR,30,TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build()
        state.put("id",work.id.toString()).put("since",System.currentTimeMillis())
        write(c,state)
        try {
            WorkManager.getInstance(c).enqueue(work).result.get()
        } catch (e: Exception) {
            write(c,last ?: JSONObject().put("stage","failed").put("label","Could not queue work."))
            throw e
        }
        return true
    }

    /** The service already validated the owner's utterance, operation and unlock state. */
    fun accept(c: Context, intent: Intent): Boolean {
        val op = intent.getStringExtra(PluginBuilderActivity.EXTRA_VOICE_OPERATION) ?: return false
        if (op !in NativeCandidate.voiceOperations || op == "read_source" ||
            NativeCandidate.savedAutomationToken(c) == null || !CodingEngine.hasConfigured(c)) return false
        val ids = intent.getStringExtra(PluginBuilderActivity.EXTRA_FEATURE_IDS)
        val selected = ids?.let { NativeCandidate.selectedFeatures(it) }
        val request = selected?.request ?: intent.getStringExtra(PluginBuilderActivity.EXTRA_VOICE_REQUEST).orEmpty()
        require(request.isNotBlank() && request.length <= 6000)
        val path = NativeCandidate.voicePath(intent.getStringExtra(PluginBuilderActivity.EXTRA_VOICE_PATH).orEmpty())
        val targets = selected?.targets ?: listOfNotNull(path)
        intent.putExtra(HANDLED,true)
        return enqueue(c,JSONObject().put("request",request).put("paths",JSONArray(targets))
            .put("palette",ids == null && allowPalette(NativeCandidate.automaticPaletteReleaseEnabled(c),request))
            .put("auto",NativeCandidate.automaticTestsEnabled(c))
            .put("stage","prepare").put("label","Voice coding queued"))
    }

    fun authorize(c: Context,draft: NativeCandidate.Draft): Boolean {
        require(unlocked(c))
        NativeCandidate.validateDraft(draft)
        return enqueue(c,JSONObject().put("draft",draft.json).put("stage","promote")
            .put("label","Checking the approved change…"))
    }

    fun track(c: Context,p: NativeCandidate.Promotion): Boolean {
        require(p.confirmed)
        return enqueue(c,JSONObject().put("commit",p.commit).put("tag",p.tag)
            .put("stage","release").put("label","Monitoring signed release…"))
    }
}

class VoiceBuildWorker(c: Context, params: WorkerParameters) : CoroutineWorker(c,params) {
    private val ctx = applicationContext
    private val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private fun notice(message: String, ongoing: Boolean) : android.app.Notification {
        manager.createNotificationChannel(NotificationChannel(VoiceBuild.CHANNEL,"JARVIS coding",NotificationManager.IMPORTANCE_LOW))
        val open = Intent(ctx,PluginBuilderActivity::class.java).putExtra(PluginBuilderActivity.EXTRA_UPGRADE,true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return NotificationCompat.Builder(ctx,VoiceBuild.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("JARVIS · Development").setContentText(message)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(ctx,VoiceBuild.NOTICE,open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setOngoing(ongoing).setAutoCancel(!ongoing).build()
    }
    private fun info(label: String): ForegroundInfo {
        val notification = notice(label,true)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(VoiceBuild.NOTICE,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(VoiceBuild.NOTICE,notification)
    }
    override suspend fun getForegroundInfo() = info("Starting coding task…")

    private lateinit var state: JSONObject
    private fun live() {
        if (isStopped || !VoiceBuild.owns(VoiceBuild.read(ctx),id.toString())) throw CancellationException("Cancelled")
    }
    private fun save(stage: String,label: String) {
        live()
        VoiceBuild.checkpoint(ctx,state,stage,label)
    }
    private fun finish(stage: String,label: String): Result {
        save(stage,label)
        runCatching { manager.notify(VoiceBuild.NOTICE+1,notice(label,false)) }
        return if (stage == "failed") Result.failure() else Result.success()
    }
    private fun token() = requireNotNull(NativeCandidate.savedAutomationToken(ctx))
    private fun draft() = VoiceBuild.decode(state.getString("draft"))
    private fun pin(p: NativeCandidate.Promotion) {
        state.put("commit",p.commit).put("tag",p.tag)
        save("confirm","Confirming the exact main commit…")
    }
    private suspend fun generate() {
        val request = state.getString("request")
        val paths = state.getJSONArray("paths")
        val plan = if (paths.length() == 0) NativeCandidate.discoverSourcePlan(ctx,request) else null
        val targets = plan?.targets ?: (0 until paths.length()).map { paths.getString(it) }
        val task = if (plan == null) request else request + "\nRead-only implementation blueprint (advisory):\n" + plan.blueprint
        live()
        val next = NativeCandidate.generateReviewedCandidate(ctx,targets,task,expectedBase=plan?.base)
        state.put("draft",next.json).put("task",task)
        save("test","Two reviews complete. Checking tests…")
    }

    private suspend fun runBuild(): Result {
        while (true) {
            currentCoroutineContext().ensureActive()
            live()
            val stage = state.getString("stage")
            val elapsed = System.currentTimeMillis() - state.getLong("since")
            if (elapsed !in 0L..5_400_000L) return finish("failed","Build expired. Check GitHub before retrying.")
            val label = state.getString("label")
            setForeground(info(label))
            when (stage) {
                "prepare" -> { token(); generate() }
                "test","wait","repair" -> {
                    val current = draft()
                    if (!state.optBoolean("auto") || !NativeCandidate.automaticTestsEnabled(ctx))
                        return finish("review","Review the prepared change and submit its test.")
                    val key = token()
                    val tries = state.optInt("repairs",0)
                    if (stage == "repair") {
                        val repaired = NativeCandidate.generateReviewedCandidate(ctx,current.targets,state.getString("task"),
                            current,state.getString("diagnostics"),expectedBase=current.base)
                        check(repaired.id != current.id && repaired.targets == current.targets)
                        state.put("draft",repaired.json).remove("diagnostics")
                        save("test","Repair reviewed. Checking again…")
                        continue
                    }
                    val status = NativeCandidate.testStatus(current)
                    if (stage == "test") {
                        // Persist before dispatch. Never replay an ambiguous remote write after a restart.
                        save("wait","Monitoring GitHub test…")
                        if (status == null) {
                            live()
                            check(NativeCandidate.automaticTestsEnabled(ctx) && token() == key)
                            val reply = NativeCandidate.dispatch(current,key)
                            if (!reply.startsWith("GitHub accepted candidate "))
                                return finish("review","Test not accepted. Check GitHub access.")
                        }
                        continue
                    }
                    if (status?.finished != true) {
                        if (elapsed > 35*60_000L || (status == null && elapsed > 180_000L))
                            return finish("review","Test unconfirmed. Check GitHub before resubmitting.")
                        delay(25_000L)
                        continue
                    }
                    if (status.verifiedGreen) {
                        if (state.optBoolean("palette") && NativeCandidate.automaticPaletteReleaseEnabled(ctx) &&
                            NativeCandidate.eligibleForAutomaticPaletteRelease(current)) {
                            live()
                            val promotion = NativeCandidate.promotePalette(ctx,current,key,::pin)
                            if (!promotion.confirmed) return finish("failed","Main moved. Check release history.")
                            save("release","Waiting for the signed build…")
                            continue
                        }
                        return finish("green","Tests passed. Unlock to review and authorize main.")
                    }
                    if (tries >= 2 || status.conclusion != "failure")
                        return finish("review","Test not Green. Review diagnostics.")
                    val report = NativeCandidate.diagnostics(current)
                    if (!report.contains("Failed step: Test and compile candidate without signing credentials"))
                        return finish("review","Check the failed GitHub step.")
                    state.put("diagnostics",NativeCandidate.safeRepairDiagnostics(report)).put("repairs",tries+1)
                    save("repair","Repairing failed test · " + (tries+1) + "/2")
                }
                "promote" -> {
                    val p = NativeCandidate.promote(draft(),token(),::pin)
                    if (!p.confirmed) return finish("failed","Check main before retrying.")
                    save("release","Waiting for the signed build…")
                }
                "confirm" -> {
                    if (NativeCandidate.mainHead() != state.getString("commit"))
                        return finish("failed","Push not confirmed. Check main before retrying.")
                    save("release","Checking signed release…")
                }
                "release" -> {
                    val p = VoiceBuild.release(state)
                    val status = NativeCandidate.releaseStatus(p)
                    if (!status.finished) {
                        if (elapsed > 60*60_000L) return finish("failed","Check the release in Updates.")
                        delay(30_000L)
                        continue
                    }
                    if (!status.ready) return finish("failed","Release not verified. Check GitHub.")
                    setForeground(info("Downloading and verifying signed APK…"))
                    val apk = SecureApkUpdater.downloadLatest(ctx,p.tag,p.commit)
                    if (apk == null) return finish("done","Already updated.")
                    return finish("ready","APK verified. Unlock and tap Install verified APK.")
                }
                else -> return Result.failure()
            }
        }
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        state = VoiceBuild.read(ctx) ?: return@withContext Result.success()
        if (!VoiceBuild.owns(state,id.toString())) return@withContext Result.success()
        try {
            runBuild()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (!VoiceBuild.owns(VoiceBuild.read(ctx),id.toString())) return@withContext Result.success()
            if (runAttemptCount < 4 && (e is IOException || state.optString("stage") in setOf("wait","release","confirm") ||
                    e.javaClass.simpleName.contains("ForegroundServiceStartNotAllowed"))) Result.retry()
            else finish("failed","Background task stopped. Check network, providers and GitHub status.")
        }
    }
}
