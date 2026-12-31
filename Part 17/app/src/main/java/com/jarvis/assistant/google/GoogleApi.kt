package com.jarvis.assistant.google

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** REST calls only. The caller decides whether a token exists. */
object GoogleApi {
    class HttpResult(val code: Int, val body: String)

    private val client = OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false).callTimeout(20, TimeUnit.SECONDS).build()
    private val json = "application/json".toMediaType()

    fun get(token: String, url: String): HttpResult {
        val first = call(token,url,null)
        return if (com.jarvis.assistant.ultron.UltronPolicy.canRetry("GET", first.code, 1))
            call(token,url,null) else first
    }
    fun post(token: String, url: String, body: String): HttpResult = call(token, url, body)
    fun postEmpty(token: String, url: String): HttpResult = call(token, url, "{}")

    private fun call(token: String, url: String, body: String?): HttpResult {
        val builder = Request.Builder().url(url).header("Authorization", "Bearer $token")
        val request = if (body == null) builder.get().build()
        else builder.post(body.toRequestBody(json)).build()
        client.newCall(request).execute().use { response ->
            return HttpResult(response.code, response.body?.string().orEmpty())
        }
    }

    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
