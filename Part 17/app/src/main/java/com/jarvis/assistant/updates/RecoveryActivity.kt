package com.jarvis.assistant.updates

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.*

internal object StartupGuard {
    @Volatile var recovering = false
        private set

    @Suppress("DEPRECATION")
    fun arm(c: Context): Boolean {
        val p = c.getSharedPreferences("startup_health",Context.MODE_PRIVATE)
        val code = c.packageManager.getPackageInfo(c.packageName,0).versionCode.toLong()
        val prior = p.getLong("build",0)
        val last = p.getLong("last",0)
        val count = if (code == prior && System.currentTimeMillis() - last in 0L..600_000L)
            p.getInt("count",0) else 0
        recovering = RecoveryPolicy.triggered(code,prior,count,last,System.currentTimeMillis())
        if (recovering) return true
        val started = SystemClock.elapsedRealtime()
        val delegate = Thread.getDefaultUncaughtExceptionHandler() ?: return false
        Thread.setDefaultUncaughtExceptionHandler { t, error ->
            try {
                if (SystemClock.elapsedRealtime() - started < 45000L) {
                    p.edit().putLong("build",code).putLong("last",System.currentTimeMillis())
                        .putInt("count", count + 1).commit()
                }
            } finally { delegate.uncaughtException(t,error) }
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ p.edit().clear().apply() },45000L)
        return false
    }
}

class RecoveryActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            val pad = (24 * resources.displayMetrics.density).toInt()
            setPadding(pad,pad,pad,pad)
        }
        val title = TextView(this).apply { text = "ULTRON recovery"; textSize = 23f }
        val status = TextView(this).apply { textSize = 16f }
        val retry = Button(this).apply { text = "Restore previous release" }
        val leave = Button(this).apply {
            text = "Close"
            setOnClickListener { finish() }
        }
        listOf(title,status,retry,leave).forEach { panel.addView(it) }
        setContentView(panel)
        fun restore() {
            if (!retry.isEnabled) return
            if (!packageManager.canRequestPackageInstalls()) {
                status.text = "Allow installation for ULTRON, return here and tap Restore."
                retry.text = "Installation settings"
                retry.setOnClickListener {
                    if (packageManager.canRequestPackageInstalls()) restore()
                    else startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:" + packageName)))
                }
                return
            }
            retry.isEnabled = false
            status.text = "Checking previous release…"
            scope.launch {
                try {
                    val apk = SecureApkUpdater.recovery(this@RecoveryActivity) { percent ->
                        runOnUiThread { status.text = "Recovery download · $percent%" }
                    }
                    status.text = "Signature verified. Confirm the update in Android to restore the previous code."
                    if (!isFinishing && !isDestroyed && !isChangingConfigurations)
                        SecureApkUpdater.openInstaller(this@RecoveryActivity,apk)
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { status.text = "Recovery could not be verified. Check your connection and retry." }
                finally { retry.isEnabled = true; retry.text = "Restore previous release" }
            }
        }
        retry.setOnClickListener { restore() }
        status.text = "Restores the previous app code. Stored data is not rolled back."
        if (StartupGuard.recovering && state == null) restore()
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
