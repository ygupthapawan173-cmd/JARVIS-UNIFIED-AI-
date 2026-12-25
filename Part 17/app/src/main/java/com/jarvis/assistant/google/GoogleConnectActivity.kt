package com.jarvis.assistant.google

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope

/** One account picker. A Cloud or device failure stays on screen as setup text. */
class GoogleConnectActivity : Activity() {
    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = TextView(this)
        statusText = text
        text.setPadding(48, 48, 48, 48)
        text.text = "Opening Google…"
        setContentView(text)
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(GooglePolicy.scopes.map { Scope(it) })
            .build()
        try {
            Identity.getAuthorizationClient(this).authorize(request)
                .addOnSuccessListener { result ->
                    if (result.hasResolution()) {
                        val pending = result.pendingIntent
                        if (pending == null) {
                            fail(text, "Google could not open the account screen.")
                        } else try {
                            startIntentSenderForResult(pending.intentSender, 41, null, 0, 0, 0)
                        } catch (e: Exception) {
                            fail(text, "Google could not open the account screen.")
                        }
                    } else save(result.accessToken)
                }
                .addOnFailureListener { error -> fail(text, reason(error)) }
        } catch (e: Exception) {
            fail(text, "Google Play services are missing on this phone.")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 41 || resultCode != RESULT_OK || data == null) {
            fail(statusText, "Google sign-in was not finished.")
            return
        }
        try {
            val result = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data)
            save(result.accessToken)
        } catch (e: ApiException) {
            fail(statusText, reason(e))
        }
    }

    private fun save(token: String?) {
        if (token.isNullOrBlank()) {
            fail(statusText, "Google returned no access token.")
            return
        }
        GoogleSession.save(this, token, 3600L)
        finish()
    }

    private fun fail(text: TextView, message: String) {
        GoogleSession.note(this, message)
        text.text = message + "\n\n" + GooglePolicy.setupInstructions()
    }

    private fun reason(error: Exception): String {
        val code = (error as? ApiException)?.statusCode
        return if (code == 10) {
            "Google Cloud rejected this app (error 10). Add the Android OAuth client before trying again."
        } else {
            "Google sign-in failed" + (if (code != null) " (" + code + ")." else ".")
        }
    }
}
