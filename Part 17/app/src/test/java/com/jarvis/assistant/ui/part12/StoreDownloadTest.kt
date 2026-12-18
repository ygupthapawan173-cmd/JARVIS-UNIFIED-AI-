package com.jarvis.assistant.ui.part12

import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class StoreDownloadTest {
    private val request = Request.Builder().url("https://example.invalid/catalog").build()
    private val delegate = OkHttpClient().newCall(request)

    // The fake never starts a socket or touches the network.
    private class Fake(base: Call, val start: (Callback) -> Unit) : Call by base {
        override fun enqueue(responseCallback: Callback) = start(responseCallback)
    }

    @Test fun refreshCancelsCallAndIgnoresLateFailure() = runBlocking {
        lateinit var callback: Callback
        val call = Fake(delegate) { callback = it }
        var published = false
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            call.readStoreText()
            published = true
        }
        job.cancelAndJoin()
        assertTrue(delegate.isCanceled())
        callback.onFailure(delegate, IOException("Canceled"))
        assertFalse(published)
    }

    private fun reply(code: Int, text: String) = Fake(delegate) {
        it.onResponse(delegate, Response.Builder().request(request)
            .protocol(Protocol.HTTP_1_1).code(code).message("Test")
            .body(text.toResponseBody()).build())
    }

    @Test fun preservesSizeLimitAndHttpErrors() = runBlocking {
        assertEquals("[]", reply(200, "[]").readStoreText())
        val rateLimit = runCatching { reply(429, "").readStoreText() }.exceptionOrNull()
        assertEquals("GitHub HTTP 429", rateLimit?.message)
        val oversized = runCatching { reply(200, "x".repeat(2_000_001)).readStoreText() }.exceptionOrNull()
        assertEquals("GitHub response too large.", oversized?.message)
    }
}
