package com.jarvis.assistant.evolution

import android.content.Context
import java.util.Locale

internal enum class Area(val title: String, val target: String) {
    VOICE("Voice", "JarvisConversationService.kt"),
    DEVICE("Device commands", "device command"),
    SEARCH("Web search", "web search"),
    CHAT("Chat", "chat"),
    PLUGIN("Plugin", "PluginBuilderActivity.kt"),
    VISION("Screen", "screen detection"),
    PLAN("Planner", "planner"),
    MATH("Math", "calculator"),
    MONEY("Currency", "currency"),
    WEATHER("Weather", "WeatherTool.kt");

    companion object {
        fun topic(input: String): Area {
            val q = input.take(600).lowercase(Locale.ROOT)
            return when {
                listOf("weather","వాతావరణ","వర్షం").any { it in q } -> WEATHER
                listOf("currency","కరెన్సీ","exchange rate").any { it in q } -> MONEY
                listOf("calculate","లెక్క","math").any { it in q } -> MATH
                listOf("remind","schedule","గుర్తు చేయి","ప్లాన్").any { it in q } -> PLAN
                listOf("search","research","వెతుకు","సెర్చ్").any { it in q } -> SEARCH
                listOf("screen","స్క్రీన్").any { it in q } -> VISION
                listOf("torch","flashlight","volume","టార్చ్","వాల్యూమ్","open app").any { it in q } -> DEVICE
                listOf("plugin","ప్లగిన్").any { it in q } -> PLUGIN
                else -> CHAT
            }
        }

        fun tool(name: String) = when {
            name.startsWith("plugin_") || name in setOf("native_development","synthesize_tool") -> PLUGIN
            name in setOf("war_room","web_search","builtin_chrome_search","search_in_chrome","open_website") -> SEARCH
            name in setOf("screen_copilot","look_and_answer","click_ui_element","type_text","scroll_screen") -> VISION
            name in setOf("plan_task","run_goal") -> PLAN
            name == "solve_math_visual" -> MATH
            name in setOf("set_volume","set_brightness","set_flashlight","open_app","press_key") -> DEVICE
            else -> null
        }
    }
}

internal enum class Outcome { OK, ERROR, TIMEOUT, UNANSWERED, CONNECTION }

internal data class Signal(val day: Long, val area: Area, val outcome: Outcome) {
    fun encode() = "$day,$area,$outcome"
    companion object {
        fun decode(line: String): Signal? = runCatching {
            val (day, area, result) = line.split(',')
            Signal(day.toLong(), Area.valueOf(area), Outcome.valueOf(result))
        }.getOrNull()
    }
}

internal class Summary(events: List<Signal>) {
    private val counts = events.groupingBy { it.area }.eachCount()
    val top = counts.maxByOrNull { it.value }?.key
    val missed = events.count { it.outcome == Outcome.UNANSWERED }
    val errors = events.count { it.outcome !in setOf(Outcome.OK, Outcome.UNANSWERED) }
    private val issues = events.filter { it.outcome != Outcome.OK }
        .groupingBy { it.area to it.outcome }.eachCount().maxByOrNull { it.value }
    val repeats = issues?.value ?: 0
    val focus = issues?.key?.first ?: top
    val kind = issues?.key?.second
    val actionable = repeats >= 3
    val report = if (events.isEmpty()) "ఇంకా డేటా లేదు." else buildString {
        append("Top area · ${top?.title} (${top?.let { counts[it] }})\nErrors · $errors    Unanswered · $missed")
        if (issues != null) append("\n${focus?.title} · $kind × $repeats")
        if (actionable) append("\n${focus?.title}లో సమస్య మళ్లీ వచ్చింది. కారణం పరిశీలించండి.")
    }
    val request get() = "Investigate ${focus?.target}: observed $kind $repeats times. " +
        "Check existing behavior first. Reproduce before changing anything. If confirmed, make a minimal fix and add a regression test. Preserve existing controls."
}

internal object Evolution {
    private const val DAY = 86400000L
    private const val LIMIT = 400
    private fun day() = System.currentTimeMillis() / DAY
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("evolution_counts_v1", Context.MODE_PRIVATE)
    internal fun recent(raw: String, now: Long) = raw.lineSequence().mapNotNull(Signal.Companion::decode)
        .filter { it.day in (now - 29)..now }.toList().takeLast(LIMIT)

    // Only enum identifiers and UTC days reach storage. No text, tool arguments or exception details.
    @Synchronized private fun update(c: Context, add: Signal? = null): List<Signal> {
        val p = prefs(c)
        val raw = p.getString("events", "").orEmpty()
        val items = recent(raw, day()).toMutableList()
        if (add != null) {
            if (items.size == LIMIT) items.removeAt(0)
            items.add(add)
        }
        val value = items.joinToString("\n") { it.encode() }
        if (raw != value) p.edit().putString("events", value).apply()
        return items
    }

    fun record(c: Context, area: Area?, result: Outcome) {
        if (area == null) return
        runCatching {
            val log = update(c, Signal(day(), area, result))
            if (result == Outcome.OK || log.takeLast(60).count { it.area == area && it.outcome == result } >= 3)
                EvolutionPipeline.schedule(c)
        }
    }
    fun tool(c: Context, name: String, ok: Boolean) =
        record(c, Area.tool(name), if (ok) Outcome.OK else Outcome.ERROR)

    fun history(c: Context) = update(c)
    fun clear(c: Context) {
        EvolutionPipeline.reset(c)
        synchronized(this) { prefs(c).edit().clear().apply() }
    }
    fun summary(c: Context) = Summary(runCatching { update(c) }.getOrDefault(emptyList()))

    @Synchronized fun voice(c: Context): String {
        val s = summary(c)
        if (s.top == null) return ""
        return "\n[Local Evolution summary, last 30 days, up to 400 observations] " +
            s.report + "\n" + EvolutionPipeline.forecast(c) + "\nOnly if asked for an evolution report, summarize in the user's language. " +
            "Counts are observations, not a diagnosis. Never trigger actions from this summary."
    }

    @Synchronized fun hint(c: Context): String {
        val p = prefs(c)
        val s = summary(c)
        if (!s.actionable || p.getLong("hint",-1L) == day()) return ""
        p.edit().putLong("hint",day()).apply()
        return "\n\n${s.focus?.title}లో సమస్య ${s.repeats} సార్లు వచ్చింది. వివరాలకు /evolution"
    }
}
