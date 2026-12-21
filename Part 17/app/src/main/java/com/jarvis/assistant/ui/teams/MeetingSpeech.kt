package com.jarvis.assistant.ui.teams

import android.os.Handler
import android.os.Looper
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.AudioPlayer
import com.jarvis.assistant.network.GeminiLiveWebSocket
import com.jarvis.assistant.background.JarvisConversationService as Live
import kotlinx.coroutines.*
import org.json.JSONObject

/** A role owns exactly one output socket. The service retains the existing mic and echo gate. */
internal class MeetingSpeech(
    private val seat: TeamRoster.Seat,
    private val request: String,
    private val player: AudioPlayer,
    private val caption: (String) -> Unit,
    private val failed: (String) -> Unit,
    private val shared:Boolean=false
) : GeminiLiveWebSocket.Listener {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var active = true
    private var sent = false
    private var received = false
    private var done = false
    private val words = StringBuilder()
    private val prefs = JarvisApp.instance.preferences
    private val socket = GeminiLiveWebSocket(
        prefs.apiKey.trim(), prefs.aiModel, seat.voice, seat.prompt(), this
    ).apply { discussionOnly = true }

    fun begin() {
        if (shared) {
            if(!Live.useMeetingVoice(this,seat.prompt()+"\n"+request)) {
                failed("JARVIS Live busy • Resume or retry")
                return
            }
        } else socket.connect(scope)
        main.postDelayed({
            if(active && !done && !received) failed("No audio received • Check Live connection")
        },if(shared) 14000L else 8500L)
    }

    fun canSwitch() = !shared && !received
    private fun post(action: () -> Unit) {
        main.post { if (active && !done) action() }
    }

    override fun onConnectionStateChanged(status: String) = post {
        if (status == "LIVE" && !sent) {
            sent = true
            socket.sendClientContent(request)
        } else if (status.contains("COOLDOWN") || status.contains("QUOTA")) {
            failed("Voice quota reached • Retry later")
        } else if (status == "OFFLINE" || status.startsWith("ERROR") || status.startsWith("RECONNECT")) {
            failed("Voice unavailable • Retry or skip")
        }
    }
    override fun onAudioDataReceived(pcmData: ByteArray) = post {
        if (pcmData.isNotEmpty() && Live.meetingPlayer() === player && Live.isSessionOn.value) {
            if (!received) {
                player.meetingPitch = seat.pitch
                player.notifyTurnStarted()
                received = true
            }
            player.enqueueAudio(pcmData)
        }
    }
    override fun onAssistantTextReceived(textChunk: String) = post {
        if (words.length < 4000) {
            words.append(textChunk)
            caption(words.toString().trim())
        }
    }
    override fun onTurnCompleted() = post {
        done = true
        player.notifyTurnComplete()
        if (!received) failed("No voice received • Retry or skip")
    }
    override fun onUserTextReceived(textChunk: String) = Unit
    override fun onInterrupted() = post { failed("Interrupted • Resume when ready") }
    override fun onToolCall(callId: String, name: String, args: JSONObject) = post {
        failed("Discussion only • No action taken")
    }
    override fun onError(message: String, isFatal: Boolean, errorCode: String?) = post {
        failed(when (errorCode) {
            "QUOTA_EXCEEDED" -> "Voice quota reached • Retry later"
            "SETUP_REJECTED" -> "Model rejected ${seat.voice} • Skip or retry"
            else -> "Voice connection failed • Retry or skip"
        })
    }

    fun drained() = done && received && !player.isPlaying()
    fun playing() = received && player.isPlaying()
    fun answer() = words.toString().trim()
    fun close() {
        active = false
        main.removeCallbacksAndMessages(null)
        if(shared) Live.detachMeetingVoice(this) else socket.disconnect()
        scope.cancel()
        if (received) {
            if (player.isPlaying()) player.flush()
            player.meetingPitch = null
        }
    }
}
