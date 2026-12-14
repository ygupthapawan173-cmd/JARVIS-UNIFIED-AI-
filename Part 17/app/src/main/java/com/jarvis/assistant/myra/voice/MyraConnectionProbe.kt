package com.jarvis.assistant.myra.voice

import android.os.SystemClock
import com.jarvis.assistant.myra.profile.MyraProfile
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** User-triggered setup-only check. No AudioRecord, AudioTrack, text or audio upload. */
internal object MyraConnectionProbe {
    suspend fun check(profile: MyraProfile, key: String): String {
        val candidate = profile.copy(enabled = true)
        if (!candidate.valid() || key.isBlank()) return "Save a valid model and MYRA key first"
        val transport = MyraLiveTransport()
        val ticket = runCatching { transport.connect(candidate, key) }.getOrElse {
            return "Unable to initialize MYRA Live"
        }
        var terminal = false
        var result = "Live setup timed out"
        try {
            val until = SystemClock.elapsedRealtime() + 16_000L
            loop@ while (SystemClock.elapsedRealtime() < until) {
                when (transport.poll(ticket)) {
                    is MyraLiveEvent.Ready -> { result = "MYRA Live setup accepted"; break@loop }
                    is MyraLiveEvent.Ended -> { terminal = true; result = "Live setup rejected or connection failed"; break@loop }
                    else -> delay(50L)
                }
            }
        } finally {
            // Even on screen destruction cancel the connection and briefly await its terminal event.
            transport.disconnect(ticket)
            withContext(NonCancellable) {
                val until = SystemClock.elapsedRealtime() + 5_000L
                while (!terminal && SystemClock.elapsedRealtime() < until) {
                    if (transport.poll(ticket) is MyraLiveEvent.Ended) terminal = true
                    else delay(50L)
                }
            }
        }
        return if (terminal) result else "Setup check ended; socket closure not confirmed"
    }
}
