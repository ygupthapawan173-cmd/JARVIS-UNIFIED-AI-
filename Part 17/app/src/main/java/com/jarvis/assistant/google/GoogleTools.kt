package com.jarvis.assistant.google

import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.jarvis.assistant.automation.features.FeatureTools
import com.jarvis.assistant.security.SecurityGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/** Gmail, Calendar and Drive. Never reports a connection when Cloud sign-in is missing. */
object GoogleTools {
    private val names = setOf(
        "google_connect", "google_status", "google_disconnect",
        "gmail_search", "gmail_read", "gmail_reply", "gmail_trash", "gmail_untrash",
        "calendar_today", "calendar_create", "drive_search"
    )

    fun handles(name: String) = name in names

    fun declarations() = listOf(
        FeatureTools.decl("google_connect", "Start Google sign-in for Gmail, Calendar and Drive. Telugu: Google కనెక్ట్ చెయ్. If Cloud is not configured, the result explains the setup and is not a successful connection."),
        FeatureTools.decl("google_status", "Say whether Google is actually connected. Never invent a connection."),
        FeatureTools.decl("google_disconnect", "Forget the saved Google access token after the user agrees. Telugu: Google ఆపు."),
        FeatureTools.decl("gmail_search", "Search the connected Gmail inbox.", mapOf("query" to FeatureTools.prop("STRING", "Gmail search, such as is:unread or from:name.")), listOf("query")),
        FeatureTools.decl("gmail_read", "Read one Gmail message by id from gmail_search.", mapOf("id" to FeatureTools.prop("STRING", "Gmail message id.")), listOf("id")),
        FeatureTools.decl("gmail_reply", "Send a reply after the user confirms.", mapOf(
            "thread_id" to FeatureTools.prop("STRING", "Gmail thread id."),
            "to" to FeatureTools.prop("STRING", "Reply address."),
            "subject" to FeatureTools.prop("STRING", "Subject."),
            "body" to FeatureTools.prop("STRING", "Reply text."),
            "confirm" to FeatureTools.prop("BOOLEAN", "True only after the user agreed.")
        ), listOf("thread_id", "to", "subject", "body")),
        FeatureTools.decl("gmail_trash", "Move one message to trash after the user confirms. This is not a permanent delete.", mapOf(
            "id" to FeatureTools.prop("STRING", "Message id."),
            "confirm" to FeatureTools.prop("BOOLEAN", "True only after the user agreed.")
        ), listOf("id")),
        FeatureTools.decl("gmail_untrash", "Restore one message from trash.", mapOf("id" to FeatureTools.prop("STRING", "Message id.")), listOf("id")),
        FeatureTools.decl("calendar_today", "List today's events from the connected primary calendar."),
        FeatureTools.decl("calendar_create", "Create a calendar event after the user confirms.", mapOf(
            "title" to FeatureTools.prop("STRING", "Event title."),
            "start" to FeatureTools.prop("STRING", "Local start, yyyy-MM-dd'T'HH:mm."),
            "minutes" to FeatureTools.prop("INTEGER", "Duration. Default 60."),
            "confirm" to FeatureTools.prop("BOOLEAN", "True only after the user agreed.")
        ), listOf("title", "start")),
        FeatureTools.decl("drive_search", "Search Drive file names. Does not download file contents.", mapOf("name" to FeatureTools.prop("STRING", "Part of the file name.")), listOf("name"))
    )

    suspend fun execute(context: Context, name: String, args: JSONObject, result: JSONObject): Boolean {
        if (!handles(name)) return false
        when (name) {
            "google_connect" -> connect(context, result)
            "google_status" -> status(context, result)
            "google_disconnect" -> disconnect(context, result)
            else -> withContext(Dispatchers.IO) { remote(context, name, args, result) }
        }
        return true
    }

    private fun connect(context: Context, result: JSONObject) {
        val intent = Intent(context, GoogleConnectActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isFailure) {
            FeatureTools.fail(result, "Could not open Google sign-in. Open Google & Chat and tap Connect Google.")
            return
        }
        result.put("success", false)
        result.put("connected", false)
        result.put("message", "The Google account screen is opening. It is not connected yet. If that screen fails, call google_status and read the setup. Do not invent a connection.")
    }

    private fun status(context: Context, result: JSONObject) {
        val connected = GoogleSession.connected(context)
        result.put("success", true)
        result.put("connected", connected)
        result.put("message", GoogleSession.statusMessage(context))
    }

    private suspend fun disconnect(context: Context, result: JSONObject) {
        val ok = SecurityGate.approve(context, "Disconnect Google", "Remove the saved Gmail, Calendar and Drive access.", true)
        if (!ok) {
            FeatureTools.fail(result, "Google stays connected. The user did not agree.")
            return
        }
        val token = GoogleSession.token(context)
        GoogleSession.disconnect(context)
        if (token.isNotBlank()) {
            runCatching {
                Identity.getAuthorizationClient(context).clearToken(
                    ClearTokenRequest.builder().setToken(token).build()
                )
            }
        }
        result.put("success", true)
        result.put("connected", false)
        result.put("message", "The saved Google token was removed from this phone.")
    }

    private suspend fun remote(context: Context, name: String, args: JSONObject, result: JSONObject) {
        if (!GoogleSession.connected(context)) {
            result.put("success", false)
            result.put("connected", false)
            result.put("message", GoogleSession.statusMessage(context))
            return
        }
        if (GooglePolicy.needsConfirm(name)) {
            val ok = SecurityGate.approve(context, name, args.toString().take(300), true)
            if (!ok) {
                FeatureTools.fail(result, "The user did not allow " + name + ".")
                return
            }
        }
        val token = GoogleSession.token(context)
        try {
            val msgId = args.optString("id").trim()
            if (name in setOf("gmail_read", "gmail_trash", "gmail_untrash") && msgId.isBlank()) {
                FeatureTools.fail(result, "Missing Gmail message id.")
                return
            }
            val encodedId = GoogleApi.encode(msgId)
            val http = when (name) {
                "gmail_search" -> GoogleApi.get(token, "https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=5&q=" + GoogleApi.encode(args.optString("query")))
                "gmail_read" -> GoogleApi.get(token, "https://gmail.googleapis.com/gmail/v1/users/me/messages/" + encodedId + "?format=metadata&metadataHeaders=From&metadataHeaders=Subject")
                "gmail_reply" -> GoogleApi.post(token, "https://gmail.googleapis.com/gmail/v1/users/me/messages/send", replyBody(args))
                "gmail_trash" -> GoogleApi.postEmpty(token, "https://gmail.googleapis.com/gmail/v1/users/me/messages/" + encodedId + "/trash")
                "gmail_untrash" -> GoogleApi.postEmpty(token, "https://gmail.googleapis.com/gmail/v1/users/me/messages/" + encodedId + "/untrash")
                "calendar_today" -> GoogleApi.get(token, todayUrl())
                "calendar_create" -> GoogleApi.post(token, "https://www.googleapis.com/calendar/v3/calendars/primary/events", eventBody(args))
                "drive_search" -> GoogleApi.get(token, "https://www.googleapis.com/drive/v3/files?pageSize=8&fields=files(id,name,mimeType)&q=" + GoogleApi.encode(GooglePolicy.driveQuery(args.optString("name"))))
                else -> return
            }
            if (http.code == 401) {
                GoogleSession.disconnect(context)
                GoogleSession.note(context, "Google asked for sign-in again.")
                result.put("success", false)
                result.put("connected", false)
                result.put("message", GoogleSession.statusMessage(context))
                return
            }
            if (http.code !in 200..299) {
                FeatureTools.fail(result, "Google · " + com.jarvis.assistant.ai.ConnectorHealth.label(http.code))
                return
            }
            val lines = when (name) {
                "gmail_search" -> GooglePolicy.gmailLines(http.body, emptyList())
                "gmail_read" -> listOf(GooglePolicy.messageLine(http.body))
                "calendar_today" -> GooglePolicy.calendarLines(http.body)
                "drive_search" -> GooglePolicy.driveLines(http.body)
                else -> listOf("Done.")
            }
            result.put("success", true)
            result.put("connected", true)
            result.put("message", if (lines.isEmpty()) "No matching items." else lines.joinToString("\n").take(2000))
        } catch (e: Exception) {
            FeatureTools.fail(result, "Google call failed: " + e.javaClass.simpleName)
        }
    }

    private fun cleanHeader(value: String): String =
        value.replace("\r", " ").replace("\n", " ").trim()

    private fun replyBody(args: JSONObject): String {
        val to = cleanHeader(args.optString("to"))
        val subject = cleanHeader(args.optString("subject"))
        val raw = "To: $to\r\nSubject: $subject\r\n\r\n${args.optString("body")}"
        val encoded = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray())
        val payload = JSONObject().put("raw", encoded)
        val threadId = args.optString("thread_id").trim()
        if (threadId.isNotBlank()) payload.put("threadId", threadId)
        return payload.toString()
    }

    private fun eventBody(args: JSONObject): String {
        val minutes = args.optInt("minutes", 60).coerceIn(5, 480)
        val start = args.optString("start").trim()
        val end = runCatching {
            java.time.OffsetDateTime.parse(start).plusMinutes(minutes.toLong()).toString()
        }.recoverCatching {
            java.time.ZonedDateTime.parse(start).plusMinutes(minutes.toLong()).toOffsetDateTime().toString()
        }.recoverCatching {
            java.time.LocalDateTime.parse(start).plusMinutes(minutes.toLong()).toString()
        }.getOrDefault(start)
        return JSONObject()
            .put("summary", args.optString("title"))
            .put("start", JSONObject().put("dateTime", start).put("timeZone", ZoneId.systemDefault().id))
            .put("end", JSONObject().put("dateTime", end).put("timeZone", ZoneId.systemDefault().id))
            .toString()
    }

    private fun todayUrl(): String {
        val zone = ZoneId.systemDefault()
        val start = LocalDate.now(zone).atStartOfDay(zone).toInstant().toString()
        val end = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant().toString()
        return "https://www.googleapis.com/calendar/v3/calendars/primary/events?singleEvents=true&orderBy=startTime&maxResults=10&timeMin=" +
            GoogleApi.encode(start) + "&timeMax=" + GoogleApi.encode(end)
    }
}
