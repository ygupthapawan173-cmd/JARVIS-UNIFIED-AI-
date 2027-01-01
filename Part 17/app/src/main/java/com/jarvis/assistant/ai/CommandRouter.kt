package com.jarvis.assistant.ai

import android.content.Context
import com.jarvis.assistant.automation.accessibility.TeachTask
import com.jarvis.assistant.ultron.UltronHealth
import com.jarvis.assistant.automation.features.TaskTools
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.automation.appfunctions.AppFunctionsStatus
import com.jarvis.assistant.call.CallAssistantStore
import com.jarvis.assistant.pro.JvaPlugins
import com.jarvis.assistant.routine.Routine
import com.jarvis.assistant.routine.RoutineStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** Universal command interface: type "/" commands in chat. They run on the phone (no AI call unless the command needs one). */
object CommandRouter {
    private fun p(c: Context) = c.getSharedPreferences("jarvis_notes_tasks", Context.MODE_PRIVATE)
    private fun list(c: Context, key: String): MutableList<String> = try { val a = JSONArray(p(c).getString(key, "[]")); (0 until a.length()).map { a.getString(it) }.toMutableList() } catch (e: Exception) { mutableListOf() }
    private fun save(c: Context, key: String, l: List<String>) = p(c).edit().putString(key, JSONArray(l).toString()).apply()

    val HELP = """
Commands (type them in chat):
/pcstatus export|import · /youtube <search> · /whatsapp <contact> | <draft>
/health · /connections · /suggest · /notifications [app]
/wake classic|onnx|status
/teach <name> · /lessons · /stopreplay · /replay <name> · /unlearn <name>
/plan · /replan <remaining steps, one per line>
/remember <fact>      save something about you
/memory <word>        search what I remember
/status <option|off>  set "Now I am ..." (e.g. /status Sleeping)
/remind HH:mm <text>  one-time reminder today/tomorrow
/pinky               connect apps and review scheduled results
/schedule HH:mm <task>  ULTRON DOES the task at that time (add 'daily' at the end to repeat)
/note <text>   /notes   /notes clear
/todo add <task>   /todo   /todo done <number>
/weather <city>
/translate <language> <text>
/summarize <web address>
/goal <objective>     autonomous step-by-step execution
/background <question>  queue read-only web research and analysis
/jobs   view progress or result   /stopgoal   cancel or clear
/connections   check Gmail, Calendar, Drive and GitHub
/offline <command>   local English or Telugu commands
/warroom <problem>    4-agent Planner, Researcher, Builder, Critic
/synthesize <tool>    AI self-codes, tests & installs a verified plugin
/graph [keyword]      inspect deduplicated Living Knowledge Graph
/plugins              list installed plugins
/appfunctions         check native AppFunctions availability (read-only)
/plugin-create <request>  create a documented HTTPS tool plugin draft
/tool-search <keywords>  discover public tools, APIs and libraries
/source <file>        open read-only source
/upgrade <request>    open reviewed native upgrade
/repair <request>     open reviewed native repair
/feature <request>    open reviewed native feature builder
/features             discover source-index-based feature ideas
/feature-plan 2,4     preview selected feature source batches (read only)
""".trim()

    suspend fun run(c: Context, line: String): String {
        val parts = line.trim().removePrefix("/").split(Regex("\\s+"), limit = 2)
        val cmd = parts[0].lowercase(); val arg = parts.getOrElse(1) { "" }.trim()
        return try {
            when (cmd) {
                "help", "?" -> HELP
                "appfunctions" -> if (arg.isBlank()) AppFunctionsStatus.report(c) else "Usage: /appfunctions"
                "remember" -> if (arg.isBlank()) "Usage: /remember <fact>" else JarvisApp.instance.memoryManager.rememberFact(arg)
                "pcstatus" -> if (arg !in setOf("export","import")) "Usage: /pcstatus export|import" else {
                    c.startActivity(android.content.Intent(c,com.jarvis.assistant.ultron.StatusExchange::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("export",arg=="export"))
                    "Choose a JSON file for status $arg."
                }
                "youtube" -> if (arg.isBlank()) "Usage: /youtube <query>" else
                    JarvisApp.instance.youTubeAutomationManager.searchYouTube(arg)
                "whatsapp" -> if ('|' !in arg) "Usage: /whatsapp <contact> | <draft>" else withContext(Dispatchers.IO) {
                    JarvisApp.instance.whatsAppAssistant.createDraft(arg.substringBefore('|'),arg.substringAfter('|'))
                }
                "health" -> withContext(Dispatchers.IO) { UltronHealth.report(c) }
                "suggest" -> UltronHealth.advice(c)
                "notifications" -> UltronHealth.digest(arg)
                "plan" -> TaskTools.plan(c,"")
                "replan" -> TaskTools.plan(c,arg)
                "wake" -> {
                    val prefs = c.getSharedPreferences("ultron_extras",Context.MODE_PRIVATE)
                    when (arg) {
                        "classic","onnx" -> {
                            prefs.edit().putBoolean("onnx",arg == "onnx").apply()
                            "Next standby: $arg. Restart the assistant to switch immediately."
                        }
                        "","status" -> "Selected: " + (if (prefs.getBoolean("onnx",false)) "onnx" else "classic") +
                            "\n" + com.jarvis.assistant.audio.WakeDiagnostics.report(c)
                        else -> "Usage: /wake classic|onnx|status"
                    }
                }
                "stopreplay" -> { TeachTask.stopAll(); "Stop requested." }
                "teach" -> TeachTask.begin(arg)
                "lessons" -> TeachTask.names(c).joinToString("\n").ifBlank { "No recorded lessons." }
                "unlearn" -> if (TeachTask.exists(c,arg)) { TeachTask.remove(c,arg); "Lesson deleted." } else "Lesson not found."
                "replay" -> {
                    val response = JSONObject()
                    if (TeachTask.exists(c,arg)) TeachTask.replay(c,arg,response)
                    else com.jarvis.assistant.pro.MacroStore.run(c,arg,response)
                    response.optString("message","No result.")
                }
                "memory" -> withContext(Dispatchers.IO) {
                    val app = JarvisApp.instance
                    val hits = app.memoryRepository.findRecent(arg.take(200))
                    if (hits.isEmpty() && arg.isNotBlank())
                        app.memoryManager.semanticSearch(arg,8).joinToString("\n") { it.rawText }.ifBlank { "Nothing found." }
                    else hits.joinToString("\n") { it.rawText }.ifBlank { "Nothing found." }
                }
                "status" -> {
                    val all = CallAssistantStore.statuses(c)
                    if (arg.isBlank() || arg.equals("off", true) || arg.equals("free", true)) { CallAssistantStore.setSelected(c, null); "Now I am: free. Calls ring you." }
                    else { val m = all.firstOrNull { it.equals(arg, true) } ?: run { CallAssistantStore.addStatus(c, arg); arg }; CallAssistantStore.setSelected(c, m); "Now I am: $m" }
                }
                "remind" -> remind(c, arg)
                "pinky" -> {
                    c.startActivity(android.content.Intent(c,com.jarvis.assistant.pinky.PinkyActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    "Pinky setup and results."
                }
                "schedule" -> schedule(c, arg)
                "note" -> if (arg.isBlank()) "Usage: /note <text>" else { val l = list(c, "notes"); l.add(0, java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date()) + "  " + arg); save(c, "notes", l.take(200)); "Saved." }
                "notes" -> if (arg == "clear") { save(c, "notes", emptyList()); "Notes cleared." } else list(c, "notes").take(30).joinToString("\n").ifBlank { "No notes yet." }
                "todo" -> todo(c, arg)
                "weather" -> if (arg.isBlank()) "Usage: /weather <city>" else WeatherTool.get(arg)
                "translate" -> translate(c, arg)
                "summarize" -> summarize(c, arg)
                "background" -> GoalWork.command(c, "start", arg).second
                "jobs" -> GoalWork.command(c, "status").second
                "stopgoal" -> GoalWork.command(c, "stop").second
                "connections" -> ConnectorHealth.check(c)
                "offline" -> com.jarvis.assistant.pro.OfflineAssistant.handle(c, arg)
                "goal" -> GoalEngine.run(c, arg)
                "warroom" -> AgentWarRoom.formatReport(AgentWarRoom.convene(c, arg))
                "synthesize" -> com.jarvis.assistant.pro.SelfToolArchitect.synthesizeAndInstall(c, arg)
                "graph" -> com.jarvis.assistant.data.memory.KnowledgeGraph.summary(c, arg)
                "tool-search" -> {
                    if (arg.isBlank() || arg.length > 6000) "Usage: /tool-search <keywords>"
                    else {
                        val report = com.jarvis.assistant.util.WebSearchEngine.discoverTools(arg)
                        report.answer + if (report.sources.isEmpty()) "" else "\n\nSources:\n" +
                            report.sources.joinToString("\n") { it.title + ": " + it.uri }
                    }
                }
                "plugin-create" -> {
                    if (arg.isBlank() || arg.length > 6000) "Describe the requested tool plugin (1–6000 characters)."
                    else {
                        val screen = com.jarvis.assistant.ui.part12.PluginBuilderActivity::class.java
                        val intent = android.content.Intent(c, screen)
                            .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_PLUGIN_REQUEST, arg)
                            .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_PLUGIN_CATEGORY, "tools")
                        val opened = withContext(Dispatchers.Main) {
                            com.jarvis.assistant.util.ActivityLauncherHelper.startActivitySafely(c, intent)
                        }
                        if (opened) "Plugin builder requested. No plugin installation verified." else "Open App & Skill Builder."
                    }
                }
                "features" -> com.jarvis.assistant.pro.NativeCandidate.featureDiscoveryReport()
                "feature-plan" -> com.jarvis.assistant.pro.NativeCandidate.featurePlanReport(arg)
                "source", "upgrade", "repair", "feature" -> {
                    if (arg.isBlank() || arg.length > 6000) "Provide a source file or request (1–6000 characters)."
                    else {
                        val op = when (cmd) {
                            "source" -> "read_source"
                            "upgrade" -> "self_upgrade"
                            "repair" -> "self_repair"
                            else -> "add_feature"
                        }
                        val keyguard = c.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
                        if (keyguard?.isDeviceLocked == true) "Unlock before opening development review."
                        else {
                            val screen = com.jarvis.assistant.ui.part12.PluginBuilderActivity::class.java
                            val intent = android.content.Intent(c, screen)
                                .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_VOICE_OPERATION, op)
                                .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_VOICE_REQUEST, arg)
                            val path = if (cmd == "source") com.jarvis.assistant.pro.NativeCandidate.voicePath(arg, true) else null
                            if (path != null) intent.putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_VOICE_PATH, path)
                            val opened = withContext(Dispatchers.Main) {
                                com.jarvis.assistant.util.ActivityLauncherHelper.startActivitySafely(c, intent)
                            }
                            if (opened) "Development review screen requested. No changes applied." else "Open App & Skill Builder; unlock if needed."
                        }
                    }
                }
                "plugins" -> JvaPlugins.list(c).joinToString("\n") { "- " + it.name + " (" + it.category + ") " + if (JvaPlugins.isEnabled(c, it.id)) "ON" else "OFF" }.ifBlank { "No plugins installed." }
                else -> "Unknown command /$cmd. Type /help."
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { "Command failed: " + (e.message ?: e.javaClass.simpleName) }
    }

    private fun remind(c: Context, arg: String): String {
        val m = Regex("^(\\d{1,2}):(\\d{2})\\s+(.+)$").find(arg) ?: return "Usage: /remind 18:30 call mom"
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        if (h > 23 || min > 59) return "That is not a time."
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, min); set(Calendar.SECOND, 0) }
        if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1)
        RoutineStore.put(c, Routine("once_" + RoutineStore.newId(), "reminder", "Reminder", setOf(cal.get(Calendar.DAY_OF_WEEK)), h * 60 + min, 0, "", m.groupValues[3], 0, true))
        return "Reminder set for " + RoutineStore.fmt(h * 60 + min) + (if (cal.get(Calendar.DAY_OF_YEAR) != Calendar.getInstance().get(Calendar.DAY_OF_YEAR)) " tomorrow" else " today") + ": " + m.groupValues[3]
    }

    private fun schedule(c: Context, arg0: String): String {
        val m = Regex("^(\\d{1,2}):(\\d{2})\\s+(.+)$").find(arg0) ?: return "Usage: /schedule 18:30 call Rahim   (add 'daily' at the end to repeat every day)"
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        if (h > 23 || min > 59) return "That is not a time."
        var text = m.groupValues[3].trim(); var repeat = "none"
        if (text.endsWith(" daily", true)) { repeat = "daily"; text = text.dropLast(6).trim() } else if (text.endsWith(" weekly", true)) { repeat = "weekly"; text = text.dropLast(7).trim() }
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, min); set(Calendar.SECOND, 0) }
        if (cal.timeInMillis <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_YEAR, 1)
        val item = com.jarvis.assistant.pro.ScheduleManager.create(c, "task", text, cal.timeInMillis, repeat)
        return (if (item.route.isNotBlank()) "Pinky · " else "") + "Scheduled for " + java.text.SimpleDateFormat("EEE d MMM HH:mm", java.util.Locale.getDefault()).format(cal.time) + (if (repeat != "none") " ($repeat)" else "") + ": " + text
    }

    private fun todo(c: Context, arg: String): String {
        val l = list(c, "todo")
        return when {
            arg.startsWith("add ") -> { l.add(arg.removePrefix("add ").trim()); save(c, "todo", l); "Added. You have " + l.size + " task(s)." }
            arg.startsWith("done ") -> { val i = arg.removePrefix("done ").trim().toIntOrNull(); if (i == null || i < 1 || i > l.size) "Give the task number." else { val t = l.removeAt(i - 1); save(c, "todo", l); "Done: $t" } }
            else -> if (l.isEmpty()) "No tasks. Add one with /todo add <task>." else l.mapIndexed { i, t -> (i + 1).toString() + ". " + t }.joinToString("\n")
        }
    }

    private suspend fun translate(c: Context, arg: String): String {
        val sp = arg.split(Regex("\\s+"), limit = 2)
        if (sp.size < 2) return "Usage: /translate Bangla Good morning"
        val r = AiClient.chat(c, "Translate the user's text to ${sp[0]}. Output only the translation.", listOf(AiMessage("user", sp[1])), strong = false)
        return r.text ?: ("Translation failed: " + r.error)
    }

    private suspend fun summarize(c: Context, url: String): String {
        if (!url.startsWith("http")) return "Usage: /summarize https://..."
        val text = withContext(Dispatchers.IO) {
            try {
                val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
                http.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()).execute().use { r ->
                    val html = r.body?.string().orEmpty()
                    html.replace(Regex("(?is)<(script|style|noscript)[^>]*>.*?</\\1>"), " ").replace(Regex("(?s)<[^>]+>"), " ").replace(Regex("&nbsp;|&amp;|&#\\d+;"), " ").replace(Regex("\\s+"), " ").take(14_000)
                }
            } catch (e: Exception) { "" }
        }
        if (text.length < 200) return "I could not read that page."
        val r = AiClient.chat(c, "Summarize this web page in 6 short bullet points, then one line saying how trustworthy it looks (author, date, sources).", listOf(AiMessage("user", text)), strong = false)
        return r.text ?: ("Summary failed: " + r.error)
    }
}
