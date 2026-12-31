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
    internal fun releaseRequested(request: String): Boolean {
        val q = request.lowercase(java.util.Locale.ROOT)
        if (!allowPalette(true,q) || listOf("do not", "don't", "not now", "only review", "no publish",
                "చేయొద్దు", "చెయ్యొద్దు", "వద్దు", "కాదు", "cheyaku", "vaddu").any { it in q }) return false
        return Regex("""\b(?:push to main|publish (?:it|this)|release (?:it|this)|push (?:it|this|chey[a-z]*))\b|(?:పుష్|రిలీజ్|పబ్లిష్) (?:చేయి|చేయ్|చెయ్|చెయ్యి|చేసేయ్|చేసెయ్)""").containsMatchIn(q)
    }

    internal fun pollDelay(ms: Long) = when {
        ms < 120_000 -> 20_000L
        ms < 600_000 -> 45_000L
        else -> 90_000L
    }

    // Check the actual transcript before allowing a model-selected operation to write code.
    fun reportOnly(text: String): Boolean {
        val q = text.lowercase(java.util.Locale.ROOT).replace(Regex("\\s+")," ").trim()
        if (q.isBlank()) return false
        fun containsAny(vararg terms: String) = terms.any { q.contains(it) }
        val check = containsAny("check","diagnos","report","inspect","cheppu","cheppava","చెక్","చెక్‌",
            "చూడు","చూసి","చెప్పు","చెప్పవా","రిపోర్ట్","ఉన్నాయా","undaa","unnaya","any errors")
        val issue = containsAny("error","bug","issue","problem","fail","health","ఎర్రర్","ఎరర్","ఎర్రోర్",
            "లోప","సమస్య","ఫెయిల్","బగ్","diagnos","evolution report","ఎవల్యూషన్ రిపోర్ట్")
        if (!check || !issue) return false
        if (containsAny("don't fix","do not fix","without fixing","report only","just tell me",
                "fix cheyaku","ఫిక్స్ చేయకు","మార్చకు","రిపోర్ట్ మాత్రమే")) return true
        return !containsAny("fix","repair","resolve","patch","implement","modify","upgrade","write code",
            "ఫిక్స్","రిపేర్","సరిచే","సరి చే","పరిష్కరి","మార్చు","కోడ్ రాయి")
    }

    fun localReport(c: Context): String {
        val snapshot = runCatching { read(c) }.getOrNull()
        val last = snapshot?.let {
            if (it.optString("stage") == "failed") it.optString("reason","Last build stopped. No specific error was saved.")
            else it.optString("label").take(170)
        } ?: "No saved build."
        return "ULTRON local observations only (30 days, up to 400). " +
            com.jarvis.assistant.evolution.Evolution.summary(c).report +
            "\nBuild: " + last + "\nCoding provider configured: " + CodingEngine.hasConfigured(c) +
            "; GitHub key saved: " + (NativeCandidate.savedAutomationToken(c) != null) +
            "; automatic tests: " + NativeCandidate.automaticTestsEnabled(c) +
            ". No live connectivity or source scan performed."
    }

    data class Failure(val reason: String,val transient: Boolean = false)

    // Only return fixed labels and status codes. Never persist exception text or expose credentials.
    fun explain(e: Exception): Failure {
        val msg = e.message.orEmpty()
        val http = Regex("HTTP ([1-5][0-9]{2})").find(msg)?.groupValues?.get(1)
        val github = msg.contains("GitHub",true)
        val service = if (github) "GitHub" else "Coding provider"
        return when {
            e.javaClass.simpleName.contains("ForegroundServiceStartNotAllowed") ->
                Failure("Android blocked background execution. Reopen ULTRON.",true)
            e is java.net.SocketTimeoutException -> Failure("Network timeout.",true)
            e is java.net.UnknownHostException -> Failure("Network name lookup failed.",true)
            e is IOException -> Failure("Network or file transfer interrupted.",true)
            msg.contains("quota cooldown",true) || http == "429" -> Failure("$service rate limit. Wait before retrying.",true)
            http != null -> Failure("$service HTTP $http" + when (http) {
                "401","403" -> " · Check access and quota."
                "404" -> " · Resource unavailable."
                else -> "."
            },http in setOf("408","500","502","503","504"))
            msg.contains("No supported") || msg.contains("unsupported files") ->
                Failure("No valid target. Name one supported feature and the change you want.")
            msg.contains("already running") -> Failure("Another code review is running.",true)
            msg.contains("connection or response failed") -> Failure("Coding provider did not respond.",true)
            msg.contains("Main changed") || msg.contains("stale",true) -> Failure("Source changed. Start a fresh request.")
            msg.contains("Configure Kilo") -> Failure("Set up a coding provider.")
            msg.contains("GitHub key missing") -> Failure("Save the GitHub key again.")
            e is org.json.JSONException || msg.contains("Invalid source plan") -> Failure("Invalid structured response.")
            e is NativeCandidate.ReviewRejected || msg.contains("Review pass") -> Failure("Code review rejected this change.")
            else -> Failure("Stopped (" + e.javaClass.simpleName.take(55) + ").")
        }
    }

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
        if (!unlocked(c) || op !in NativeCandidate.voiceOperations || op == "read_source" ||
            NativeCandidate.savedAutomationToken(c) == null || !CodingEngine.hasConfigured(c)) return false
        val spoken = intent.getStringExtra(PluginBuilderActivity.EXTRA_VOICE_REQUEST).orEmpty()
        val ids = intent.getStringExtra(PluginBuilderActivity.EXTRA_FEATURE_IDS)
        val selected = ids?.let { NativeCandidate.selectedFeatures(it) }
        val request = selected?.request ?: intent.getStringExtra(PluginBuilderActivity.EXTRA_VOICE_REQUEST).orEmpty()
        require(request.isNotBlank() && request.length <= 6000)
        val path = NativeCandidate.voicePath(intent.getStringExtra(PluginBuilderActivity.EXTRA_VOICE_PATH).orEmpty())
        val targets = selected?.targets ?: listOfNotNull(path)
        intent.putExtra(HANDLED,true)
        return enqueue(c,JSONObject().put("request",request).put("paths",JSONArray(targets))
            .put("palette",ids == null && allowPalette(NativeCandidate.automaticPaletteReleaseEnabled(c),spoken))
            .put("releaseRequested", releaseRequested(spoken))
            .put("auto", true)
            .put("handsFree", true)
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
        manager.createNotificationChannel(NotificationChannel(VoiceBuild.CHANNEL,"ULTRON coding",NotificationManager.IMPORTANCE_LOW))
        val open = Intent(ctx,PluginBuilderActivity::class.java).putExtra(PluginBuilderActivity.EXTRA_UPGRADE,true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return NotificationCompat.Builder(ctx,VoiceBuild.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("ULTRON · Development").setContentText(message)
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
        if (!label.contains(" Retry ")) state.remove("phase")
        VoiceBuild.checkpoint(ctx,state,stage,label)
    }
    private fun finish(stage: String,label: String): Result {
        save(stage,label)
        runCatching { manager.notify(VoiceBuild.NOTICE+1,notice(label,false)) }
        return if (stage == "failed") Result.failure() else Result.success()
    }
    private fun token() = requireNotNull(NativeCandidate.savedAutomationToken(ctx)) { "GitHub key missing" }
    private fun draft() = VoiceBuild.decode(state.getString("draft"))
    private fun pin(p: NativeCandidate.Promotion) {
        state.put("commit",p.commit).put("tag",p.tag)
        save("confirm","Confirming the exact main commit…")
    }
    private suspend fun generate() {
        val request = state.getString("request")
        save("prepare","Checking source targets…")
        val paths = state.getJSONArray("paths")
        val plan = if (paths.length() == 0) NativeCandidate.discoverSourcePlan(ctx,request) else null
        val targets = plan?.targets ?: (0 until paths.length()).map { paths.getString(it) }
        val task = if (plan == null) request else request + "\nRead-only implementation blueprint (advisory):\n" + plan.blueprint
        live()
        save("prepare","Generating code…")
        val next = NativeCandidate.generateReviewedCandidate(ctx,targets,task,expectedBase=plan?.base) { note ->
            save("prepare",if (note.startsWith("Review")) "Reviewing code…" else "Preparing source changes…")
        }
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
                "prepare" -> {
                    if (VoiceBuild.reportOnly(state.optString("request")))
                        return finish("done","Read-only request. Check Evolution for the local report.")
                    token()
                    generate()
                }
                "test","wait","repair" -> {
                    val current = draft()
                    if (!state.optBoolean("handsFree") && (!state.optBoolean("auto") || !NativeCandidate.automaticTestsEnabled(ctx)))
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
                            check((state.optBoolean("handsFree") || NativeCandidate.automaticTestsEnabled(ctx)) && token() == key)
                            val reply = NativeCandidate.dispatch(current,key)
                            if (!reply.startsWith("GitHub accepted candidate "))
                                return finish("review","Test not accepted. Check GitHub access.")
                        }
                        continue
                    }
                    if (status?.finished != true) {
                        if (elapsed > 35*60_000L || (status == null && elapsed > 180_000L))
                            return finish("review","Test unconfirmed. Check GitHub before resubmitting.")
                        delay(VoiceBuild.pollDelay(elapsed))
                        continue
                    }
                    if (status.verifiedGreen) {
                        if (NativeCandidate.mainHead() != current.base)
                            return finish("review","Main changed since testing. Prepare a fresh patch.")
                        if (state.optBoolean("palette") && NativeCandidate.automaticPaletteReleaseEnabled(ctx) &&
                            NativeCandidate.eligibleForAutomaticPaletteRelease(current)) {
                            live()
                            val promotion = NativeCandidate.promotePalette(ctx,current,key,::pin)
                            if (!promotion.confirmed) return finish("failed","Main moved. Check release history.")
                            save("release","Waiting for the signed build…")
                            continue
                        }
                        if (state.optBoolean("handsFree") && state.optBoolean("releaseRequested")) {
                            save("promote","Publishing the requested change after verified tests.")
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
                    if (state.optBoolean("handsFree") && !state.optBoolean("releaseRequested"))
                        return finish("green","Tests passed. Unlock to review and authorize main.")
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
                        delay(VoiceBuild.pollDelay(elapsed))
                        continue
                    }
                    if (!status.ready) return finish("failed","Release not verified. Check GitHub.")
                    setForeground(info("Downloading and verifying signed APK…"))
                    val apk = SecureApkUpdater.downloadLatest(ctx,p.tag,p.commit)
                    if (apk == null) return finish("done","Already updated.")
                    return finish("ready","Signed update verified. Open ULTRON after unlocking to install.")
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
            val stage = state.getString("stage")
            val failure = VoiceBuild.explain(e)
            val phase = state.optString("phase").ifBlank {
                when (stage) {
                    "prepare" -> state.getString("label").substringBefore("…").take(65)
                    "test","wait" -> "GitHub test"
                    "repair" -> "Repair"
                    "promote","confirm" -> "Main verification"
                    else -> "Release verification"
                }
            }
            state.put("phase",phase)
            val reason = "$phase · " + failure.reason
            state.put("reason",reason)
            if (runAttemptCount < 4 && stage != "promote" &&
                (failure.transient || stage in setOf("wait","release","confirm"))) {
                save(stage,"$reason Retry " + (runAttemptCount+1) + "/4")
                Result.retry()
            } else finish("failed",reason)
        }
    }
}
