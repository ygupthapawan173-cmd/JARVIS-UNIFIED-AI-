package com.jarvis.assistant.automation

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.delay

internal object UiAvailability {
    fun ready(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isInteractive == true &&
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false &&
        context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false

    // Use only for UI steps. Network, speech, timers and local device controls do not wait.
    suspend fun await(context: Context): Boolean {
        if (ready(context)) return true
        val start = SystemClock.elapsedRealtime()
        while (!ready(context)) {
            if (SystemClock.elapsedRealtime() - start >= 600_000L) return false
            delay(400)
        }
        delay(400)
        return ready(context)
    }
}
