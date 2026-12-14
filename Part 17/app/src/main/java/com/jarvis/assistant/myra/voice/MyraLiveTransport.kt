package com.jarvis.assistant.myra.voice

import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.jarvis.assistant.myra.profile.MyraPersona
import com.jarvis.assistant.myra.profile.MyraProfile
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.TimeUnit

internal sealed interface MyraLiveEvent {
    data class Ready(val generation: Long) : MyraLiveEvent
    data class Audio(val pcm24k: ByteArray) : MyraLiveEvent
    data class Transcript(val input: Boolean, val text: String, val finished: Boolean = false) : MyraLiveEvent
    data object Interrupted : MyraLiveEvent
    data object TurnComplete : MyraLiveEvent
    data object GoAway : MyraLiveEvent
    data class Ended(val detail: String) : MyraLiveEvent
}

/**
 * Standalone MYRA transport. The caller owns consent, audio capture/playback and mic handoff.
 * No service is registered and no sockets open until the caller explicitly invokes connect.
 * No JARVIS/VEELA preferences, prompts or session objects are referenced.
 */
internal class MyraLiveTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
) {
    private val gate = MyraLiveGate()
    private val handler = Handler(Looper.getMainLooper())
    private val events = ArrayDeque<MyraLiveEvent>()
    private var socket: WebSocket? = null
    private var setupTimer: Runnable? = null
    private var stopReason: String? = null

    @Synchronized fun connect(profile: MyraProfile, apiKey: String): Long {
        require(profile.enabled && profile.valid())
        require(apiKey.isNotBlank())
        check(gate.phase == LivePhase.IDLE)
        val setup = setupMessage(profile)
        val request = Request.Builder().url(ENDPOINT).header("x-goog-api-key", apiKey).build()
        val token = gate.begin()
        events.clear()
        stopReason = null
        try {
            socket = client.newWebSocket(request, listener(token, setup))
            val timeout = Runnable { setupExpired(token) }
            setupTimer = timeout
            handler.postDelayed(timeout, 15_000L)
        } catch (e: Exception) {
            clearTimer()
            val ws = socket
            if (ws == null) {
                gate.ended(token)
                events.addLast(MyraLiveEvent.Ended("Connection initialization failed"))
            } else {
                // A created socket is not terminal until its actual callback arrives.
                gate.stop(token)
                stopReason = "Connection initialization failed"
                ws.cancel()
            }
        }
        return token
    }

    @Synchronized fun isReady(token: Long): Boolean = gate.canSend(token)

    /** Supply only 16 kHz mono PCM16 little-endian, up to 200 ms per chunk. */
    @Synchronized fun sendPcm(token: Long, pcm: ByteArray): Boolean {
        if (!gate.canSend(token) || !MyraLiveGate.validPcm(pcm.size)) return false
        val audio = JSONObject().put("mimeType", "audio/pcm;rate=16000")
            .put("data", Base64.encodeToString(pcm, Base64.NO_WRAP))
        return send(token, JSONObject().put("realtimeInput", JSONObject().put("audio", audio)))
    }

    @Synchronized fun sendText(token: Long, text: String): Boolean {
        if (!gate.canSend(token) || text.isBlank() || text.length > 8000) return false
        return send(token, JSONObject().put("realtimeInput", JSONObject().put("text", text)))
    }

    @Synchronized fun endAudio(token: Long): Boolean =
        send(token, JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)))

    @Synchronized fun poll(token: Long): MyraLiveEvent? =
        if (token == gate.generation) events.pollFirst() else null

    /** Terminal socket callback is still required before another connect; this does not release a recorder. */
    @Synchronized fun disconnect(token: Long) {
        if (!gate.stop(token)) return
        stopReason = "Stopped"
        clearTimer()
        events.clear()
        socket?.cancel()
    }

    private fun setupMessage(p: MyraProfile): String {
        val persona = when (p.persona) {
            MyraPersona.FRIENDLY -> "Use a warm, natural and friendly tone."
            MyraPersona.PROFESSIONAL -> "Use a concise, professional tone."
            MyraPersona.ASSISTANT -> "Be a helpful and concise personal assistant."
        }
        val language = when (p.language) {
            "te-IN" -> "Speak natural Telugu."
            "hi-IN" -> "Speak natural Hindi."
            "en-IN" -> "Speak English."
            else -> "Match the user's language."
        }
        val voice = p.voice.name.lowercase(Locale.ROOT).replaceFirstChar { it.uppercaseChar() }
        val parts = JSONArray().put(JSONObject().put("text", "You are MYRA. $persona $language"))
        val generation = JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", JSONObject().put("voiceConfig",
                JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))))
        val setup = JSONObject()
            .put("model", "models/" + p.model.removePrefix("models/"))
            .put("systemInstruction", JSONObject().put("parts", parts))
            .put("generationConfig", generation)
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
        return JSONObject().put("setup", setup).toString()
    }

    private fun send(token: Long, message: JSONObject): Boolean {
        if (!gate.canSend(token)) return false
        val ws = socket ?: return false
        if (ws.queueSize() > MAX_SEND_QUEUE || !ws.send(message.toString())) {
            fail(token, "Transport send queue unavailable")
            return false
        }
        return true
    }

    @Synchronized private fun setupExpired(token: Long) {
        if (token == gate.generation && gate.phase in setOf(LivePhase.CONNECTING, LivePhase.SETUP)) {
            fail(token, "Setup timed out")
        }
    }

    private fun clearTimer() {
        setupTimer?.let { handler.removeCallbacks(it) }
        setupTimer = null
    }

    private fun fail(token: Long, detail: String) {
        if (!gate.stop(token)) return
        stopReason = detail
        events.clear()
        clearTimer()
        socket?.cancel()
    }

    private fun emit(token: Long, event: MyraLiveEvent) {
        if (events.size >= MAX_EVENTS) {
            fail(token, "Playback or transcript consumer is too slow")
            return
        }
        events.addLast(event)
    }

    private fun listener(token: Long, setup: String) = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(this@MyraLiveTransport) {
                if (socket !== webSocket || !gate.opened(token)) {
                    webSocket.cancel()
                    return
                }
                if (!webSocket.send(setup)) fail(token, "Setup send failed")
            }
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            receive(token, webSocket, text)
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (bytes.size > MAX_MESSAGE_CHARS) {
                synchronized(this@MyraLiveTransport) {
                    if (socket === webSocket) fail(token, "Oversized server message")
                }
                return
            }
            receive(token, webSocket, bytes.utf8())
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(this@MyraLiveTransport) {
                if (socket !== webSocket) return
                gate.stop(token)
                clearTimer()
                webSocket.close(code, null)
            }
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
            terminal(token, webSocket, "Socket closed ($code)")
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            terminal(token, webSocket, "Connection failed" + (response?.code?.let { " ($it)" } ?: ""))
    }

    @Synchronized private fun terminal(token: Long, ws: WebSocket, detail: String) {
        if (socket !== ws || !gate.ended(token)) return
        clearTimer()
        socket = null
        events.clear()
        events.addLast(MyraLiveEvent.Ended(stopReason ?: detail))
        stopReason = null
    }

    @Synchronized private fun receive(token: Long, ws: WebSocket, message: String) {
        if (socket !== ws || token != gate.generation || gate.phase == LivePhase.STOPPING) return
        if (message.length > MAX_MESSAGE_CHARS) {
            fail(token, "Oversized server message")
            return
        }
        try {
            val root = JSONObject(message)
            if (root.has("error")) {
                fail(token, "Provider reported an error")
                return
            }
            if (root.has("setupComplete") && gate.ready(token)) {
                clearTimer()
                emit(token, MyraLiveEvent.Ready(token))
            }
            if (!gate.canSend(token)) return
            if (root.has("goAway")) emit(token, MyraLiveEvent.GoAway)
            val content = root.optJSONObject("serverContent") ?: return
            if (content.optBoolean("interrupted")) {
                // Drop audio not yet consumed; the playback adapter must also flush its own queue.
                events.removeAll { it is MyraLiveEvent.Audio }
                emit(token, MyraLiveEvent.Interrupted)
            } else {
                val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts")
                if (parts != null) for (i in 0 until parts.length()) {
                    val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                    val mime = inline.optString("mimeType")
                    if (mime != "audio/pcm;rate=24000") continue
                    val encoded = inline.optString("data")
                    if (encoded.length > MAX_AUDIO_BASE64) {
                        fail(token, "Oversized audio frame")
                        return
                    }
                    val pcm = Base64.decode(encoded, Base64.DEFAULT)
                    if (pcm.isNotEmpty() && pcm.size % 2 == 0) emit(token, MyraLiveEvent.Audio(pcm))
                    if (!gate.canSend(token)) return
                }
            }
            for (input in listOf(true, false)) {
                if (!gate.canSend(token)) return
                val field = if (input) "inputTranscription" else "outputTranscription"
                val transcription = content.optJSONObject(field) ?: continue
                val text = transcription.optString("text")
                val finished = transcription.optBoolean("finished", false)
                if (text.isNotEmpty() || finished) {
                    // Do not silently truncate a candidate to an exact command.
                    if (text.length > 8000) {
                        fail(token, "Oversized transcript")
                        return
                    }
                    emit(token, MyraLiveEvent.Transcript(input, text, finished))
                }
            }
            if (gate.canSend(token) && content.optBoolean("turnComplete")) emit(token, MyraLiveEvent.TurnComplete)
        } catch (e: Exception) {
            fail(token, "Invalid server message")
        }
    }

    companion object {
        private const val ENDPOINT = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val MAX_MESSAGE_CHARS = 512_000
        private const val MAX_AUDIO_BASE64 = 128_000
        private const val MAX_SEND_QUEUE = 256_000L
        private const val MAX_EVENTS = 32
    }
}
