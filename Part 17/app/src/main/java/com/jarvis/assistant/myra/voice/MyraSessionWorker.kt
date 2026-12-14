package com.jarvis.assistant.myra.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import androidx.core.content.ContextCompat
import com.jarvis.assistant.myra.profile.AndroidMyraProfileStorage
import com.jarvis.assistant.myra.profile.MyraCredentialStore
import com.jarvis.assistant.myra.profile.MyraProfileRepository
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-use host for the independent MYRA session. Caller owns the actual global lease
 * and foreground lifecycle. A host must not replace this object or grant another lease
 * while a BLOCKED session still exists. No service or wake activation is registered here.
 */
internal class MyraSessionWorker(
    context: Context,
    private val ticket: Long,
    private val leaseAndConsent: () -> Boolean,
    private val onPhase: (Long, MyraRuntimePhase) -> Unit
) {
    private val app = context.applicationContext
    private val thread = HandlerThread("MyraVoiceWorker")
    private val main = Handler(Looper.getMainLooper())
    private val started = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private var handler: Handler? = null
    private var runtime: MyraAndroidRuntime? = null
    private var lastPhase: MyraRuntimePhase? = null

    private fun allowed(): Boolean = !stopRequested.get() &&
        ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
        runCatching { leaseAndConsent() }.getOrDefault(false)

    private fun publish(phase: MyraRuntimePhase) {
        if (lastPhase == phase) return
        lastPhase = phase
        main.post { onPhase(ticket, phase) }
    }

    @Synchronized fun start(): Boolean {
        if (stopRequested.get() || !started.compareAndSet(false, true)) return false
        val h = try {
            thread.start()
            Handler(thread.looper)
        } catch (_: Exception) {
            runCatching { thread.quitSafely() }
            return false
        }
        handler = h
        val posted = h.post {
            if (!allowed()) { finishWithoutRuntime(); return@post }
            val config = runCatching {
                val profile = MyraProfileRepository(AndroidMyraProfileStorage(app)).load()
                val key = MyraCredentialStore(app).read()
                if (profile.enabled && profile.valid() && !key.isNullOrBlank()) profile to key else null
            }.getOrNull()
            if (config == null || !allowed()) { finishWithoutRuntime(); return@post }
            // Construction has no recorder or socket side effects.
            val r = runCatching {
                MyraAndroidRuntime(app, config.first, config.second, ::allowed)
            }.getOrNull()
            if (r == null) { finishWithoutRuntime(); return@post }
            runtime = r
            if (!r.start()) r.stop()
            poll()
        }
        if (!posted) thread.quitSafely()
        return posted
    }

    fun stop() {
        // Revocation takes effect even while initialization or a native call is running.
        stopRequested.set(true)
    }

    private fun finishWithoutRuntime() {
        publish(MyraRuntimePhase.RELEASED)
        thread.quitSafely()
    }

    private fun poll() {
        val r = runtime ?: return
        if (!allowed()) r.stop()
        r.tick()
        publish(r.phase)
        if (r.phase == MyraRuntimePhase.RELEASED) {
            runtime = null
            thread.quitSafely()
        } else {
            // A blocked teardown keeps checking for late terminal acknowledgement.
            val interval = if (r.phase == MyraRuntimePhase.BLOCKED) 250L else 10L
            handler?.postDelayed({ poll() }, interval)
        }
    }
}
