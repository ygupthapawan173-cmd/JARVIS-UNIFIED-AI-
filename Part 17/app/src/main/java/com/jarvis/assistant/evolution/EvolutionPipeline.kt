package com.jarvis.assistant.evolution

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.ai.CodingEngine
import com.jarvis.assistant.pro.JvaPlugins
import com.jarvis.assistant.pro.NativeCandidate
import com.jarvis.assistant.util.WebSearchEngine
import kotlinx.coroutines.*
import org.json.JSONObject

internal object EvolutionPipeline {
    private const val DAY = 86_400_000L
    private var running: Job? = null
    private fun prefs(c: Context) = c.getSharedPreferences("evolution_pipeline_1", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("enabled", true)
    fun forecast(c: Context) = prefs(c).getString("prediction", "").orEmpty()
    fun report(c: Context) = listOf(forecast(c), prefs(c).getString("report","").orEmpty(),
        prefs(c).getString("state","").orEmpty()).filter { it.isNotBlank() }.joinToString("\n")
    @Synchronized fun installed(c: Context, raw: String) {
        if (plugin(c) == raw) prefs(c).edit().remove("plugin").putString("report","Helper installed").apply()
    }
    fun plugin(c: Context) = prefs(c).getString("plugin", null)
    @Synchronized fun reset(c: Context) {
        running?.cancel()
        running = null
        prefs(c).edit().clear().putBoolean("enabled", enabled(c)).apply()
    }
    @Synchronized fun toggle(c: Context) {
        val next = !enabled(c)
        if (!next) { running?.cancel(); running = null }
        prefs(c).edit().putBoolean("enabled", next).remove("state").apply()
        if (next) schedule(c)
    }

    // Use recent failures only. A subsequent pair of successful observations closes a streak.
    internal fun issue(log: List<Signal>, today: Long): Summary {
        val active = log.takeLast(60).filter { it.day in (today - 6)..today }
        val closed = mutableSetOf<Area>()
        val ok = mutableMapOf<Area,Int>()
        val open = active.asReversed().filter {
            if (it.outcome == Outcome.OK) {
                val count = (ok[it.area] ?: 0) + 1
                ok[it.area] = count
                if (count >= 2) closed.add(it.area)
                false
            } else {
                ok[it.area] = 0
                it.area !in closed
            }
        }
        return Summary(open)
    }

    internal fun predict(log: List<Signal>): Area? {
        val uses = log.filter { it.outcome == Outcome.OK }.takeLast(80).map { it.area }
        val last = uses.lastOrNull() ?: return null
        val next = uses.zipWithNext().filter { it.first == last }.map { it.second }
        return next.groupingBy { it }.eachCount().maxByOrNull { it.value }
            ?.takeIf { it.value >= 3 && it.value * 2 > next.size }?.key
    }

    private val checks = mapOf(
        Area.VOICE to "Check microphone access, audio route and connection. Test a short utterance once.",
        Area.DEVICE to "Check the requested control permission and the visible device state. Avoid replaying actions.",
        Area.SEARCH to "Check connectivity and source dates. Separate retrieval failures from missing evidence.",
        Area.CHAT to "Clarify ambiguous terms and identify missing context before answering.",
        Area.PLUGIN to "Check the installed version, switch and missing tool bindings before suggesting reinstall.",
        Area.VISION to "Check screen sharing permission, foreground window and whether the screen is protected.",
        Area.PLAN to "Confirm timezone, recurrence and reminder permission. Check for duplicate alarms.",
        Area.MATH to "Clarify units and precedence, then verify the result by substitution.",
        Area.MONEY to "Confirm currency pair, rate timestamp and direction of conversion.",
        Area.WEATHER to "Confirm city, forecast date, source freshness and timezone."
    )
    internal fun skill(area: Area, kind: Outcome): String {
        require(kind != Outcome.OK)
        val id = "evolution_" + area.name.lowercase()
        return JSONObject().put("jva",1).put("id",id).put("category","skills")
            .put("name", area.title + " helper").put("version","1.0")
            .put("description", "Guided checks for " + area.title + " · " + kind.name)
            .put("instructions","Only when asked about a " + area.title + " problem (" + kind.name +
                "), explain the following in the user's language. " + checks.getValue(area) +
                " Never execute actions or claim a fix without verification.").toString()
            .also { check(JvaPlugins.validateLocalRevision(it) == null) }
    }
    internal fun related(area: Area, labels: List<String>): Boolean {
        if (labels.any { it.substringBefore(' ') == "evolution_" + area.name.lowercase() }) return true
        val terms = when (area) {
            Area.PLAN -> listOf("planner","schedule","reminder")
            Area.DEVICE -> listOf("device command","device control")
            Area.VISION -> listOf("vision","screen")
            Area.SEARCH -> listOf("search","knowledge discovery")
            else -> listOf(area.title)
        }
        return labels.any { label -> terms.any { label.replace('_',' ').contains(it, true) } }
    }

    internal suspend fun <T> parallel(tasks: List<suspend () -> T>): List<T?> = supervisorScope {
        tasks.map { task -> async {
            try { task() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        } }.awaitAll()
    }

    @Synchronized fun schedule(context: Context) {
        val app = context.applicationContext as? JarvisApp ?: return
        if (running?.isActive == true || !enabled(app)) return
        running = app.appScope.launch(Dispatchers.IO) {
            try { runCycle(app) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { save(app) { putString("state","Evolution paused. Previous verified changes retained.") } }
        }
    }

    // A cancelled job must never repopulate cleared history.
    private suspend fun save(c: Context, edit: android.content.SharedPreferences.Editor.() -> Unit) {
        val job = currentCoroutineContext()
        synchronized(this) {
            job.ensureActive()
            prefs(c).edit().also(edit).apply()
        }
    }

    private suspend fun runCycle(c: Context) {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val log = Evolution.history(c)
        val prediction = predict(log)
        save(c) { putString("prediction", prediction?.let { "Likely next · " + it.title }) }
        if (p.contains("pending") && now - p.getLong("submitted",0L) !in 0L..DAY) {
            save(c) { remove("pending"); remove("request"); putString("state","Test expired. Check Actions.") }
        }
        if (p.contains("pending") && NativeCandidate.automaticTestsEnabled(c)) {
            verify(c, decode(p.getString("pending",null)!!), p.getString("request",null)!!, true)
            return
        }
        if (now - p.getLong("lastCycle",0L) > 7 * DAY && !p.contains("pending") && p.contains("report")) {
            save(c) { remove("report"); remove("plugin"); remove("state") }
        }
        val s = issue(log, now / DAY)
        val area = s.focus ?: return
        val kind = s.kind ?: return
        if (!s.actionable) return
        val key = area.name + "_" + kind.name
        if (now - p.getLong(key,0L) in 0L until DAY || now - p.getLong("lastCycle",0L) in 0L until 60_000L) return
        save(c) {
            putLong(key,now); putLong("lastCycle",now)
            putString("state","Checking " + area.title + "…")
            remove("plugin"); remove("report")
        }
        val findings = parallel<List<String>>(listOf(
            { JvaPlugins.list(c).map { it.id + " " + it.name } },
            { WebSearchEngine.evolutionSearch("GitHub", area.title).map { it.url } },
            { WebSearchEngine.evolutionSearch("Maven", area.title).map { it.url } }
        ))
        val installed = findings[0] ?: error("Plugin inventory unavailable")
        val gap = !related(area, installed)
        val links = findings.drop(1).flatMap { it.orEmpty() }.distinct()
        val draft = if (gap) skill(area, kind) else null
        val recovered = if (area == Area.PLUGIN) repairBindings(c) else 0
        save(c) {
            putString("plugin",draft)
            putString("report", listOf(
                area.title + " · " + kind + " × " + s.repeats,
                if (gap) "New helper ready for review" else "Related plugin already installed",
                if (recovered > 0) "Restored tool bindings · " + recovered else "",
                if (links.isEmpty()) "No public matches retrieved" else links.joinToString("\n")
            ).filter { it.isNotEmpty() }.joinToString("\n"))
            remove("state")
        }
        if (findings.drop(1).all { it == null }) save(c) { putLong(key,now - DAY + 3_600_000L) }
        if (recovered > 0 || kind == Outcome.CONNECTION || kind == Outcome.UNANSWERED) return
        val source = target(area) ?: return
        if (!NativeCandidate.automaticTestsEnabled(c) || !CodingEngine.hasConfigured(c) ||
            now - p.getLong("coding",0L) in 0L until DAY) return
        save(c) { putLong("coding",now); putString("state","Preparing repair and regression checks…") }
        val request = s.request + " Review " + source + ". " + checks.getValue(area)
        val advice = parallel<String>(listOf("Identify the smallest reproducible failure case.",
            "Design a regression test with boundary conditions.").map { role ->
            suspend {
                CodingEngine.generate(c, "Android reviewer. " + role + " No source access. Give a short hypothesis only.", request)
                    .text.orEmpty().take(500)
            }
        })
        val task = request + "\nUnverified analysis for review only:\n" + advice.filterNotNull().joinToString("\n")
        currentCoroutineContext().ensureActive()
        check(NativeCandidate.automaticTestsEnabled(c))
        val candidate = NativeCandidate.generateReviewedCandidate(c,listOf(source),task)
        check(candidate.targets == listOf(source))
        verify(c,candidate,task,false)
    }

    internal fun target(area: Area): String? = when (area) {
        Area.DEVICE -> "automation/command/CommandParser.kt"
        Area.SEARCH -> "util/WebSearchEngine.kt"
        Area.CHAT -> "ai/ChatEngine.kt"
        Area.VISION -> "vision/UiGroundingEngine.kt"
        Area.PLAN -> "pro/Planner.kt"
        Area.MATH -> "util/MathEngine.kt"
        Area.MONEY -> "util/CurrencyRepository.kt"
        Area.WEATHER -> "ai/WeatherTool.kt"
        else -> null
    }

    internal fun decode(raw: String): NativeCandidate.Draft {
        val obj = JSONObject(raw)
        val edits = obj.getJSONArray("edits")
        require(edits.length() == 1)
        val row = edits.getJSONObject(0)
        val path = row.getString("path")
        require(Area.values().any { target(it) == path })
        return NativeCandidate.draftFromEdits(obj.getString("base"),listOf(NativeCandidate.Edit(
            path,row.getString("sha256"),row.getString("before"),row.getString("after"))))
            .also { require(it.json == raw) }
    }
    fun green(c: Context) = runCatching { prefs(c).getString("green",null)?.let(::decode) }.getOrNull()

    private suspend fun repairBindings(c: Context): Int {
        var repaired = 0
        for (plugin in JvaPlugins.list(c)) {
            currentCoroutineContext().ensureActive()
            if (plugin.toolNames.isEmpty() || !JvaPlugins.isEnabled(c,plugin.id)) continue
            val before = com.jarvis.assistant.pro.PluginManager.list(c).map { it.name }.toSet()
            if (!before.containsAll(plugin.toolNames) && JvaPlugins.repairTools(c,plugin.id) == null &&
                com.jarvis.assistant.pro.PluginManager.list(c).map { it.name }.containsAll(plugin.toolNames)) repaired++
        }
        return repaired
    }

    internal fun canRetry(attempt: Int, conclusion: String, diagnostics: String) =
        attempt in 0..1 && conclusion == "failure" &&
            diagnostics.contains("Failed step: Test and compile candidate without signing credentials")

    private suspend fun verify(c: Context, initial: NativeCandidate.Draft, request: String, resume: Boolean) {
        val p = prefs(c)
        val token = NativeCandidate.savedAutomationToken(c) ?: return
        var draft = initial
        var attempt = if (resume) p.getInt("attempt",0) else 0
        var monitoring = resume
        while (true) {
            currentCoroutineContext().ensureActive()
            check(NativeCandidate.automaticTestsEnabled(c) && NativeCandidate.savedAutomationToken(c) == token)
            val existing = NativeCandidate.testStatus(draft)
            if (!monitoring) {
                save(c) {
                    putString("pending",draft.json); putString("request",request); putInt("attempt",attempt)
                    putLong("submitted",System.currentTimeMillis())
                    putString("state","Checking " + draft.id)
                }
                if (existing == null) {
                    currentCoroutineContext().ensureActive()
                    check(NativeCandidate.automaticTestsEnabled(c) && NativeCandidate.savedAutomationToken(c) == token)
                    val accepted = NativeCandidate.dispatch(draft,token)
                    if (!accepted.startsWith("GitHub accepted candidate ")) {
                        save(c) { remove("pending"); remove("request"); putString("state","Test dispatch failed. Check Actions access.") }
                        return
                    }
                }
            }
            var status = existing
            val end = p.getLong("submitted",0L) + 30 * 60_000L
            while (status?.finished != true && System.currentTimeMillis() < end) {
                delay(com.jarvis.assistant.pro.VoiceBuild.pollDelay(System.currentTimeMillis() - p.getLong("submitted",0L)))
                check(NativeCandidate.automaticTestsEnabled(c))
                status = NativeCandidate.testStatus(draft)
            }
            if (status?.verifiedGreen == true) {
                if (NativeCandidate.mainHead() != draft.base) {
                    save(c) {
                        remove("pending"); remove("request"); remove("green")
                        putString("state","Source changed. A fresh repair and test are required.")
                    }
                    return
                }
                save(c) {
                    putString("green",draft.json); remove("pending"); remove("request")
                    putString("state","CI verified · " + draft.id + " · ready for review")
                }
                return
            }
            val conclusion = status?.conclusion.orEmpty()
            val diagnostic = if (conclusion == "failure" && attempt < 2) NativeCandidate.diagnostics(draft) else ""
            if (!canRetry(attempt,conclusion,diagnostic)) {
                save(c) {
                    remove("pending"); remove("request")
                    putString("state","Candidate unverified. Installed version unchanged. Check Actions.")
                }
                return
            }
            check(NativeCandidate.automaticTestsEnabled(c) && NativeCandidate.savedAutomationToken(c) == token)
            val previous = draft
            attempt++
            save(c) { putInt("attempt",attempt); putString("state","Repair $attempt/2") }
            draft = NativeCandidate.generateReviewedCandidate(c,previous.targets,request,previous,
                NativeCandidate.safeRepairDiagnostics(diagnostic),expectedBase = previous.base)
            check(draft.id != previous.id && draft.targets == previous.targets)
            monitoring = false
        }
    }
}
