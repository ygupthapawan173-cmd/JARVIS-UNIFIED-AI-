package com.jarvis.assistant.ui.part12

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.util.ThemeManager
import java.lang.ref.WeakReference

/** Optional app lock: fingerprint / face / screen lock before JARVIS opens (Android's own prompt, no extra library). */
object AppLock {
    private const val PREFS = "jarvis_security"
    private const val COVER_TAG = "app_lock_cover"
    private var unlockedAt = 0L

    fun enabled(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("lock", false)
    fun setEnabled(c: Context, v: Boolean) { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("lock", v).apply(); unlockedAt = 0L }
    fun privacyMode(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("privacy", false)
    fun setPrivacyMode(c: Context, v: Boolean) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("privacy", v).apply()

    private class LockCover(activity: Activity) : FrameLayout(activity) {
        val onUnlock = mutableListOf<() -> Unit>()
    }

    internal fun afterUnlock(activity: Activity, action: () -> Unit) {
        val current = cover(activity)
        if (current is LockCover) current.onUnlock.add(action)
        else if (current == null) action()
    }

    internal fun cover(activity: Activity): FrameLayout? =
        activity.findViewById<ViewGroup>(android.R.id.content)?.findViewWithTag<FrameLayout>(COVER_TAG)

    /** Call from onStart: shows a cover and the system unlock prompt when the lock is on and the app was away for more than a minute. */
    fun guard(activity: Activity) {
        if (!enabled(activity) || System.currentTimeMillis() - unlockedAt < 60_000L) return
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (root.findViewWithTag<FrameLayout>(COVER_TAG) != null) return
        val cover = LockCover(activity).apply { tag = COVER_TAG; isClickable = true; elevation = 500f }
        ThemeManager.applyDynamicBackground(cover)
        val status = TextView(activity).apply {
            textSize = 13f
            setTextColor(UiKit.muted(activity))
            gravity = Gravity.CENTER
            setPadding(0, UiKit.dp(activity, 8), 0, UiKit.dp(activity, 12))
        }
        val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        col.addView(TextView(activity).apply { text = "ULTRON is locked"; textSize = 22f; setTextColor(UiKit.primary(activity)); gravity = Gravity.CENTER })
        col.addView(status)
        col.addView(UiKit.button(activity, "Unlock") { prompt(activity, cover, root, status) })
        cover.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { setMargins(UiKit.dp(activity, 48), 0, UiKit.dp(activity, 48), 0) })
        root.addView(cover)
        prompt(activity, cover, root, status)
    }

    private fun done(cover: FrameLayout, root: ViewGroup) {
        unlockedAt = System.currentTimeMillis()
        root.removeView(cover)
        pendingCover = null
        if (cover is LockCover) {
            val callbacks = cover.onUnlock.toList()
            cover.onUnlock.clear()
            callbacks.forEach { it() }
        }
    }

    @Suppress("DEPRECATION")
    private fun prompt(activity: Activity, cover: FrameLayout, root: ViewGroup, status: TextView) {
        if (Build.VERSION.SDK_INT >= 30) {
            val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            val bm = activity.getSystemService(BiometricManager::class.java)
            if (bm != null && bm.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
                val km = activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                if (!km.isDeviceSecure) { done(cover, root); return }
                status.text = "Biometric unlock unavailable; unlock your device or check security settings."
                return
            }
            val p = BiometricPrompt.Builder(activity).setTitle("Unlock ULTRON")
                .setAllowedAuthenticators(authenticators).build()
            try {
                p.authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        status.text = ""
                        done(cover, root)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        status.text = errString?.takeIf { it.isNotBlank() }?.toString()
                            ?: "Authentication canceled. Tap Unlock to try again."
                    }

                    override fun onAuthenticationFailed() {
                        status.text = "Not recognized. Try again."
                    }
                })
            } catch (_: SecurityException) {
                status.text = "Biometric permission unavailable. Check app permissions."
            }
        } else {
            val km = activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            if (!km.isDeviceSecure) { done(cover, root); return }          // no screen lock set on the phone: nothing to ask
            @Suppress("DEPRECATION") val i = km.createConfirmDeviceCredentialIntent("Unlock ULTRON", null)
            if (i != null) {
                pendingCover = WeakReference(cover) to WeakReference(root)
                activity.startActivityForResult(i, 7712)
            } else done(cover, root)
        }
    }

    private var pendingCover: Pair<WeakReference<FrameLayout>, WeakReference<ViewGroup>>? = null
    /** Call from Activity.onActivityResult on Android 9 and below. */
    fun onResult(requestCode: Int, resultCode: Int) {
        if (requestCode != 7712) return
        if (resultCode == Activity.RESULT_OK) {
            val cover = pendingCover?.first?.get()
            val root = pendingCover?.second?.get()
            if (cover != null && root != null) done(cover, root) else unlockedAt = System.currentTimeMillis()
        }
    }
}
