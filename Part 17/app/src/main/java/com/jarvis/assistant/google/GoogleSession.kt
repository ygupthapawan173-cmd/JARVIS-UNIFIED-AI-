package com.jarvis.assistant.google

import android.content.Context
import com.jarvis.assistant.ai.SecureStore

/** Access tokens stay in the existing encrypted store. A missing token is not a connection. */
object GoogleSession {
    private const val TOKEN = "google_access_token"
    private const val EXPIRY = "google_access_expiry"
    private const val ERROR = "google_last_error"

    fun token(context: Context): String = SecureStore.get(context, TOKEN)

    fun expiry(context: Context): Long = SecureStore.get(context, EXPIRY).toLongOrNull() ?: 0L

    fun connected(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean =
        GooglePolicy.usable(token(context), expiry(context), nowMs)

    fun save(context: Context, accessToken: String?, expiresInSeconds: Long?) {
        if (accessToken.isNullOrBlank()) {
            note(context, "Google returned no access token.")
            return
        }
        SecureStore.put(context, TOKEN, accessToken)
        val expiry = if (expiresInSeconds != null && expiresInSeconds > 0) {
            System.currentTimeMillis() + expiresInSeconds * 1000L
        } else 0L
        SecureStore.put(context, EXPIRY, expiry.toString())
        SecureStore.put(context, ERROR, "")
    }

    fun note(context: Context, message: String) {
        SecureStore.put(context, ERROR, message.take(500))
    }

    fun lastError(context: Context): String = SecureStore.get(context, ERROR)

    fun disconnect(context: Context) {
        SecureStore.put(context, TOKEN, "")
        SecureStore.put(context, EXPIRY, "0")
        SecureStore.put(context, ERROR, "")
    }

    fun statusMessage(context: Context): String = if (connected(context)) {
        "Google is connected for Gmail, Calendar and Drive metadata."
    } else {
        val why = lastError(context)
        if (why.isBlank()) GooglePolicy.setupInstructions() else why + "\n\n" + GooglePolicy.setupInstructions()
    }
}
