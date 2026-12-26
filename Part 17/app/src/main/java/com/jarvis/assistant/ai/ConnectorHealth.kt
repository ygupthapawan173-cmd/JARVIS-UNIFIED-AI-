package com.jarvis.assistant.ai

import android.content.Context
import com.jarvis.assistant.google.GoogleSession
import com.jarvis.assistant.pro.NativeCandidate
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** Explicit read-only probes. Do not read response bodies, print credentials or infer write access. */
internal object ConnectorHealth {
    private val client = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS)
        .followRedirects(false).retryOnConnectionFailure(false).build()

    internal fun label(code: Int) = when (code) {
        in 200..299 -> "Read check passed"
        401 -> "Sign in again (401)"
        403 -> "Check permissions, API access or quota (403)"
        404 -> "Check resource and account access (404)"
        429 -> "Rate limited (429)"
        0 -> "Network unavailable or timed out"
        else -> "HTTP $code"
    }

    suspend fun check(context: Context): String = withContext(Dispatchers.IO) {
        val google = GoogleSession.token(context).takeIf { GoogleSession.connected(context) }
        val github = NativeCandidate.savedAutomationToken(context)
        val probes = listOf(
            Triple("Gmail", google, "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=1&fields=resultSizeEstimate"),
            Triple("Calendar", google, "https://www.googleapis.com/calendar/v3/calendars/primary/events?maxResults=1&fields=kind"),
            Triple("Drive", google, "https://www.googleapis.com/drive/v3/files?pageSize=1&fields=kind"),
            Triple("GitHub Actions", github, "https://api.github.com/repos/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/actions/runs?per_page=1")
        )
        probes.map { (name, token, url) -> async {
            if (token.isNullOrBlank()) return@async "$name · " + if (name == "GitHub Actions") "No saved key" else "Sign-in required"
            val request = Request.Builder().url(url).header("Authorization","Bearer $token").get().build()
            val code = try { client.newCall(request).execute().use { it.code } }
                catch (_: java.io.IOException) { 0 }
            "$name · ${label(code)}"
        } }.awaitAll().joinToString("\n") + "\nRead checks only. Write and release permissions were not tested."
    }
}
