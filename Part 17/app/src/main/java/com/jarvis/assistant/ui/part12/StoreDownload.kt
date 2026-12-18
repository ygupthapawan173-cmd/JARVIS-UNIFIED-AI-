package com.jarvis.assistant.ui.part12

import java.io.IOException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Refresh, source changes and activity teardown cancel the actual network request. */
internal suspend fun Call.readStoreText(): String = suspendCancellableCoroutine { result ->
    result.invokeOnCancellation { this@readStoreText.cancel() }
    if (!result.isActive) return@suspendCancellableCoroutine

    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            result.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            val text = try {
                response.use {
                    if (!result.isActive) return
                    check(it.isSuccessful) { "GitHub HTTP " + it.code }
                    val body = it.body ?: error("Empty GitHub response.")
                    check(!body.source().request(2_000_001L)) { "GitHub response too large." }
                    body.string()
                }
            } catch (e: Exception) {
                result.resumeWithException(e)
                return
            }
            result.resume(text)
        }
    })
}
