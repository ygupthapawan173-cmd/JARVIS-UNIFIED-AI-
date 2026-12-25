package com.jarvis.assistant.pro

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.automation.features.NotificationStore
import com.jarvis.assistant.automation.features.ProductivityStore
import com.jarvis.assistant.call.CallAssistantStore
import com.jarvis.assistant.google.GoogleApi
import com.jarvis.assistant.google.GooglePolicy
import com.jarvis.assistant.google.GoogleSession
import com.jarvis.assistant.util.CurrencyRepository
import com.jarvis.assistant.util.LocationWeatherHelper
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Aggregates unified daily digest: device, weather, calls, notifications, calendar, todos, expenses, and market pulse. */
object DailyDigest {

    suspend fun collect(context: Context): JSONObject {
        val out = JSONObject()
        out.put("battery_percent", SafetyGuard.batteryPercent(context))
        out.put("driving_mode", SafetyGuard.isDrivingMode(context))

        try {
            val w = LocationWeatherHelper.fetchWeather(context)
            if (w != null) {
                out.put("weather_city", w.cityName)
                out.put("weather_temperature", w.temperature)
                out.put("weather_condition", w.condition)
            }
        } catch (_: Exception) { }

        // Open todos & local expenses
        val todos = ProductivityStore.load(ProductivityStore.TODO)
        val openTodos = (0 until todos.length()).mapNotNull { todos.optJSONObject(it) }
            .filter { !it.optBoolean("done", false) }
            .map { it.optString("text") }
            .filter { it.isNotBlank() }
        out.put("open_todos_count", openTodos.size)
        out.put("open_todos", JSONArray(openTodos.take(5)))
        out.put("expense_summary", ExpenseTracker.summaryJson())

        // Recent call assistant logs & notifications
        out.put("recent_calls", JSONArray(CallAssistantStore.recentSummary(context, 24)))
        val notifs = NotificationStore.recent(5, null).map { "${it.app}: ${it.title} — ${it.text}".take(140) }
        out.put("recent_notifications", JSONArray(notifs))

        // Connected Google Calendar today
        if (GoogleSession.connected(context)) {
            try {
                val zone = ZoneId.systemDefault()
                val start = LocalDate.now(zone).atStartOfDay(zone).toInstant().toString()
                val end = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant().toString()
                val url = "https://www.googleapis.com/calendar/v3/calendars/primary/events?singleEvents=true&orderBy=startTime&maxResults=6&timeMin=" +
                    GoogleApi.encode(start) + "&timeMax=" + GoogleApi.encode(end)
                val http = GoogleApi.get(GoogleSession.token(context), url)
                if (http.code in 200..299) {
                    out.put("calendar_today", JSONArray(GooglePolicy.calendarLines(http.body)))
                }
            } catch (_: Exception) { }
        }

        // NSE Market IST pulse
        out.put("nse_market_session", nseIstSessionLabel())

        try {
            CurrencyRepository.refreshAll(false)
            val btc = CurrencyRepository.convert(1.0, "BTC", "USD")
            if (btc != null) out.put("btc_usd", CurrencyRepository.formatNumber(btc))
        } catch (_: Exception) { }

        try {
            val routines = JarvisApp.instance.memoryManager.getRoutineResponse()
            if (routines.isNotBlank()) out.put("saved_routines", routines)
        } catch (_: Exception) { }

        out.put("success", true)
        out.put("message", "Full daily digest collected. Summarize clearly in the user's language.")
        return out
    }

    fun nseIstSessionLabel(nowUtc: ZonedDateTime = ZonedDateTime.now(ZoneId.of("Asia/Kolkata"))): String {
        val dow = nowUtc.dayOfWeek.value // 1=Mon .. 7=Sun
        if (dow >= 6) return "NSE Closed (Weekend)"
        val minutes = nowUtc.hour * 60 + nowUtc.minute
        return when {
            minutes in 540 until 555 -> "NSE Pre-Open (9:00–9:15 IST)"
            minutes in 555..930 -> "NSE Market Open (9:15–15:30 IST)"
            else -> "NSE Closed (After-hours IST)"
        }
    }
}
