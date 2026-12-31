package com.jarvis.assistant.google

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** Google account rules that can be tested without a device or a Cloud project. */
object GooglePolicy {
    const val SHA1 = "AD:DB:5D:2F:22:13:32:34:AE:3C:97:74:68:42:24:5D:73:3E:D5:48"
    const val PACKAGE_ID = "com.jarvis.assistant"

    val scopes = listOf(
        "https://www.googleapis.com/auth/gmail.modify",
        "https://www.googleapis.com/auth/calendar.events",
        "https://www.googleapis.com/auth/drive.metadata.readonly"
    )

    fun setupInstructions(): String = """
        Google is not connected. This is not a successful sign-in.
        1. Open Google Cloud Console and create or select a project.
        2. Enable the Gmail API, Google Calendar API and Google Drive API.
        3. Configure the OAuth consent screen and add your Gmail address as a test user.
        4. Create an Android OAuth client.
           Package name: $PACKAGE_ID
           SHA-1: $SHA1
           This SHA-1 is from the published release certificate, not a private key.
        5. Open ULTRON and say "connect Google" again, then pick the same account.
        Scopes used: gmail.modify, calendar.events, drive.metadata.readonly.
        Permanent Gmail delete is not requested.
    """.trimIndent()

    fun usable(token: String, expiryMs: Long, nowMs: Long): Boolean =
        token.isNotBlank() && (expiryMs <= 0L || nowMs + 60_000L < expiryMs)

    fun needsConfirm(tool: String): Boolean = tool in setOf(
        "gmail_reply", "gmail_trash", "gmail_untrash", "calendar_create", "google_disconnect"
    )

    fun gmailLines(listJson: String, details: List<String>): List<String> {
        val ids = ArrayList<String>()
        val arr = JSONObject(listJson).optJSONArray("messages") ?: JSONArray()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let { ids.add(it) }
        if (details.isEmpty()) return ids.map { "id " + it }
        return details
    }

    fun messageLine(json: String): String {
        val o = JSONObject(json)
        val headers = o.optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
        var from = ""
        var subject = ""
        for (i in 0 until headers.length()) {
            val h = headers.optJSONObject(i) ?: continue
            when (h.optString("name")) {
                "From" -> from = h.optString("value")
                "Subject" -> subject = h.optString("value")
            }
        }
        return listOf(from, subject, o.optString("snippet")).filter { it.isNotBlank() }.joinToString(" — ").take(500)
    }

    fun calendarLines(json: String): List<String> {
        val items = JSONObject(json).optJSONArray("items") ?: JSONArray()
        val out = ArrayList<String>()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val start = item.optJSONObject("start")?.optString("dateTime").orEmpty()
                .ifBlank { item.optJSONObject("start")?.optString("date").orEmpty() }
            out.add(listOf(start, item.optString("summary")).filter { it.isNotBlank() }.joinToString(" "))
        }
        return out
    }

    fun driveLines(json: String): List<String> {
        val files = JSONObject(json).optJSONArray("files") ?: JSONArray()
        val out = ArrayList<String>()
        for (i in 0 until files.length()) {
            val file = files.optJSONObject(i) ?: continue
            out.add(file.optString("name") + " (" + file.optString("id") + ")")
        }
        return out
    }

    fun driveQuery(name: String): String {
        val safe = name.replace("\\", "\\\\").replace("'", "\\'")
        return "name contains '$safe' and trashed = false"
    }

    fun host(url: String): String = runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
}
