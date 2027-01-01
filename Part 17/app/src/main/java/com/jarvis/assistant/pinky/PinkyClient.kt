package com.jarvis.assistant.pinky

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.net.Proxy
import java.util.concurrent.TimeUnit

internal class PinkyProblem(message: String) : Exception(message)

/** Pinky's on-device MCP service, one lease per run. No remote URLs or redirects. */
internal class PinkyClient(private val token: String, private val transport: OkHttpClient = http) : Closeable {
    private var session = ""
    private var version = "2025-06-18"
    private var sequence = 0
    private var leased = false
    var done = false

    companion object {
        private val http = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
            .connectTimeout(3,TimeUnit.SECONDS).readTimeout(55,TimeUnit.SECONDS)
            .callTimeout(60,TimeUnit.SECONDS).build()
        fun parseToken(input: String): String {
            val key = input.substringAfter("Bearer ").trim().takeWhile { it.isLetterOrDigit() || it in "-_." }
            return key.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{20,256}")) }.orEmpty()
        }
        fun decode(raw: String, id: Int): JSONObject? {
            if (raw.isBlank() || raw.trimStart().startsWith(":")) return null
            val obj = JSONObject(raw)
            if (obj.optInt("id",-1) != id) return null
            return obj.optJSONObject("result") ?: throw PinkyProblem("Pinky rejected this request.")
        }
    }

    private fun request(): Request.Builder {
        val builder = Request.Builder().url("http://127.0.0.1:7465/mcp")
            .header("Authorization","Bearer $token").header("User-Agent","ULTRON-Android/1")
            .header("Accept","application/json, text/event-stream")
        if (session.isNotEmpty()) builder.header("Mcp-Session-Id",session).header("MCP-Protocol-Version",version)
        return builder
    }

    private fun rpc(method: String, params: JSONObject, notify: Boolean = false): JSONObject {
        val id = ++sequence
        val json = JSONObject().put("jsonrpc","2.0").put("method",method).put("params",params)
        if (!notify) json.put("id",id)
        val req = request().post(json.toString().toRequestBody("application/json".toMediaType())).build()
        transport.newCall(req).execute().use { r ->
            if (r.code == 401) throw PinkyProblem("Pinky token rejected. Pair again.")
            if (!r.isSuccessful) throw PinkyProblem("Pinky HTTP ${r.code}. Check the connection.")
            if (method == "initialize") session = r.header("Mcp-Session-Id").orEmpty()
            if (notify) return JSONObject()
            val source = r.body?.source() ?: throw PinkyProblem("Empty Pinky response.")
            if (r.header("Content-Type").orEmpty().startsWith("text/event-stream")) {
                while (!source.exhausted()) {
                    val line = source.readUtf8LineStrict(524288L)
                    if (line.startsWith("data:")) decode(line.drop(5).trim(),id)?.let { return it }
                }
            } else {
                if (source.request(524289L)) throw PinkyProblem("Pinky response too large.")
                decode(source.readUtf8(),id)?.let { return it }
            }
        }
        throw PinkyProblem("Missing Pinky result.")
    }

    fun open(apps: Collection<String>, readOnly: Boolean, setup: Boolean = false) {
        require(apps.isNotEmpty())
        val hello = rpc("initialize",JSONObject().put("protocolVersion",version)
            .put("capabilities",JSONObject()).put("clientInfo",JSONObject().put("name","ULTRON").put("version","1.0")))
        version = hello.getString("protocolVersion")
        rpc("notifications/initialized",JSONObject(),true)
        leased = true
        tool("phone_connect",JSONObject().put("task",if (setup) "ULTRON connection check" else "ULTRON scheduled app task")
            .put("apps",JSONArray(apps)).put("read_only",readOnly).put("own_screen",false),setup)
    }

    fun tool(name: String, args: JSONObject, setup: Boolean = false): String {
        for (attempt in 0..1) {
            val res = rpc("tools/call",JSONObject().put("name",name).put("arguments",args))
            val text = res.getJSONArray("content").getJSONObject(0).getString("text")
            val first = text.substringBefore('\n')
            val status = first.substringBefore(" · ").removePrefix("error: ").trim()
            if (status == "approval_pending" && setup && attempt == 0) {
                val approval = first.substringAfter("approval_id: ","").substringBefore(" · ")
                if (approval.isNotBlank()) { args.put("approval_id",approval); continue }
            }
            if (res.optBoolean("isError") || status != "settled" || first.contains(" · skipped")) {
                val code = status.takeIf { it.matches(Regex("[a-z_]{2,48}")) } ?: "unverified"
                throw PinkyProblem("Pinky stopped ($code). Check permissions, background screen or approval.")
            }
            return text
        }
        throw PinkyProblem("Pinky approval required.")
    }

    override fun close() {
        if (leased) runCatching {
            rpc("tools/call",JSONObject().put("name","phone_release")
                .put("arguments",JSONObject().put("outcome",if (done) "done" else "partial")))
        }
        if (session.isNotEmpty()) runCatching { transport.newCall(request().delete().build()).execute().close() }
    }
}
