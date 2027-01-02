package com.jarvis.assistant.call

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import androidx.annotation.RequiresApi

/**
 * Android's official hook for incoming calls (role "call screening"). It gets the number reliably on every Android 10+ phone,
 * even when the PHONE_STATE broadcast does not. SMS mode: the call is rejected here and the caller gets a text.
 * Voice mode: the ring is silenced and the assistant service picks the call up.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class JarvisCallScreeningService : CallScreeningService() {

    override fun onScreenCall(details: Call.Details) {
        val c = applicationContext
        val allow = CallResponse.Builder().build()
        if (com.jarvis.assistant.updates.StartupGuard.recovering || details.callDirection != Call.Details.DIRECTION_INCOMING) { respondToCall(details, allow); return }
        val number = details.handle?.schemeSpecificPart.orEmpty()
        val shown = number.ifBlank { "hidden number" }
        val sel = CallAssistantStore.selected(c)
        when {
            !CallAssistantStore.isEnabled(c) -> { respondToCall(details, allow); return }
            sel == null -> { CallAssistantStore.trace(c, "screening $shown: no option selected, rings you"); respondToCall(details, allow); return }
            number.isNotBlank() && CallAssistantStore.isFavorite(c, number) -> { CallAssistantStore.trace(c, "screening $shown: favorite, rings you"); respondToCall(details, allow); return }
        }
        if (CallAssistantStore.mode(c) == "sms") {
            if (!CallActions.canSendSms(c, number)) {
                respondToCall(details, allow)
                CallAssistantStore.trace(c, "SMS unavailable; call allowed to ring")
                return
            }
            if (!CallActions.claim(number)) { respondToCall(details, allow); return }
            CallAssistantStore.trace(c, "screening: SMS mode")
            respondToCall(details, CallResponse.Builder().setDisallowCall(true).setRejectCall(true).setSkipNotification(false).build())
            val sent = CallActions.sendSms(c, number, CallActions.smsText(c, sel))
            CallActions.record(c, number.ifBlank { "Hidden number" }, sel, "SMS mode: call declined, " + if (sent) "text message sent" else "text message could not be sent", "", number)
        } else {
            // Never silence an incoming call before the assistant can actually handle it.
            // The foreground watcher or PHONE_STATE receiver handles voice mode after ringing.
            respondToCall(details, allow)
            CallAssistantStore.trace(c, "voice mode: call allowed; waiting for foreground watcher")
        }
    }
}
