package com.jarvis.assistant.myra.voice

import android.content.Context
import android.os.SystemClock
import com.jarvis.assistant.myra.profile.MyraProfile

/**
 * Isolated Android session adapter. Construct and tick on one foreground-service worker.
 * The host must provide actual exclusive mic ownership, current consent and OS permission.
 * No service registration, wake recognizer, reconnect or automatic session activation.
 */
internal class MyraAndroidRuntime(
    context: Context,
    profile: MyraProfile,
    apiKey: String,
    private val authorized: () -> Boolean
) {
    private val audio = MyraAndroidAudio(context.applicationContext)
    private val transport = MyraLiveTransport()
    private var ended = false
    private var ready = false
    private val pending = ArrayDeque<MyraLiveEvent>()
    private val returnCommand = MyraReturnCommand()

    private val port = object : MyraRuntimePort {
        override fun connect(): Long = transport.connect(profile, apiKey)
        override fun ready(token: Long): Boolean = ready && transport.isReady(token)
        override fun openAudio(): Boolean = audio.open(ready, authorized())
        override fun pump(token: Long): Boolean {
            if (!authorized()) return false
            while (pending.isNotEmpty()) {
                when (val event = pending.removeFirst()) {
                    is MyraLiveEvent.Audio -> if (!audio.enqueue(event.pcm24k)) return false
                    MyraLiveEvent.Interrupted -> if (!audio.interrupt()) return false
                    MyraLiveEvent.GoAway -> return false
                    is MyraLiveEvent.Transcript -> {
                        // Stop this runtime and return to standby after release. A separate
                        // local JARVIS wake or explicit user action is required to start it.
                        if (returnCommand.accept(event.input, event.text, event.finished)) return false
                    }
                    else -> Unit
                }
            }
            if (!audio.drainPlayback()) return false
            val pcm = audio.readPcm(authorized()) ?: return false
            return pcm.isEmpty() || (authorized() && transport.sendPcm(token, pcm))
        }
        override fun closeAudio(): Boolean {
            pending.clear()
            return audio.close()
        }
        override fun disconnect(token: Long) = transport.disconnect(token)
        override fun terminal(token: Long): Boolean {
            // Transport bounds its event queue; this loop consumes at most one bounded batch.
            repeat(32) {
                when (val event = transport.poll(token) ?: return ended) {
                    is MyraLiveEvent.Ready -> ready = true
                    is MyraLiveEvent.Ended -> { ended = true; pending.clear(); return true }
                    MyraLiveEvent.Interrupted -> {
                        pending.removeAll { it is MyraLiveEvent.Audio }
                        if (driver.phase == MyraRuntimePhase.ACTIVE) pending.addLast(event)
                    }
                    else -> if (driver.phase == MyraRuntimePhase.ACTIVE) pending.addLast(event)
                }
            }
            return ended
        }
    }
    private val driver: MyraRuntimeDriver = MyraRuntimeDriver(port, authorized, SystemClock::elapsedRealtime)
    val phase: MyraRuntimePhase get() = driver.phase
    fun start(): Boolean = driver.start()
    fun tick() = driver.tick()
    fun stop() = driver.stop()
}
