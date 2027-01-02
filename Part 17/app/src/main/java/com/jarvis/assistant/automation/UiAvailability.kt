package com.jarvis.assistant.automation

import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal object UiAvailability {
    private val screenChanges = MutableStateFlow(0L)

    fun signalChange() { screenChanges.value++ }

    fun ready(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isInteractive == true &&
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false &&
        context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false

    // Screen events are only hints. Recheck the actual device and command state after waking.
    suspend fun await(context: Context, current: () -> Boolean = { true }): Boolean {
        if (ready(context)) return current()
        return waitForReady(current, { ready(context) }) {
            val observed = screenChanges.value
            if (!ready(context)) {
                // Revalidate cancellation even on devices that suppress screen broadcasts.
                withTimeoutOrNull(15_000L) { screenChanges.first { it != observed } }
            }
            delay(400)
        }
    }

    internal suspend fun waitForReady(current: () -> Boolean, unlocked: () -> Boolean, wait: suspend () -> Unit): Boolean {
        while (current()) {
            if (unlocked()) return current()
            wait()
        }
        return false
    }
}
