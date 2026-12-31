package com.jarvis.assistant.ui.part12

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.ai.ActivityLog
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.call.CallAssistantService
import com.jarvis.assistant.util.ThemeManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Settings > Security & Backup: app lock, privacy mode, emergency stop, activity history, backup / restore. */
class SecurityActivity : AppCompatActivity() {

    private lateinit var col: LinearLayout
    private var includeKeys = false

    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? -> if (uri != null) doExport(uri) }
    private val import = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> if (uri != null) doImport(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        col = UiKit.page(this, "Security & Backup")
        render()
    }

    private fun sw(text: String, on: Boolean, change: (Boolean) -> Unit): Switch = Switch(this).apply {
        this.text = text; isChecked = on; setTextColor(UiKit.primary(this@SecurityActivity)); textSize = 14f
        setOnCheckedChangeListener { _: CompoundButton, v: Boolean -> change(v) }
    }

    private fun render() {
        col.removeAllViews()
        val a = UiKit.card(this)
        a.addView(UiKit.label(this, "Lock and privacy", 15f, bold = true))
        a.addView(sw("Lock ULTRON with fingerprint / face / screen lock", AppLock.enabled(this)) { AppLock.setEnabled(this, it) })
        a.addView(sw("Privacy mode: hide message text in notifications", AppLock.privacyMode(this)) { AppLock.setPrivacyMode(this, it) })
        a.addView(UiKit.label(this, "API keys are stored encrypted with the Android Keystore.", 12f, muted = true))
        col.addView(a)

        val e = UiKit.card(this)
        e.addView(UiKit.label(this, "Emergency stop", 15f, bold = true))
        e.addView(UiKit.label(this, "Stops the voice session and call assistant at once. Open ULTRON again to start them.", 12f, muted = true))
        e.addView(UiKit.button(this, "STOP EVERYTHING") {
            try { startService(Intent(this, JarvisConversationService::class.java).setAction(JarvisConversationService.ACTION_STOP_ALL)) } catch (ex: Exception) { }
            CallAssistantService.stopWatch(this)
            ActivityLog.add(this, "Emergency stop used")
            Toast.makeText(this, "Everything stopped", Toast.LENGTH_SHORT).show()
        })
        col.addView(e)

        val b = UiKit.card(this)
        b.addView(UiKit.label(this, "Backup and restore", 15f, bold = true))
        b.addView(UiKit.label(this, "Saves your settings, personas, routines, plugins, notes and call options to one file. Restore it on a new phone.", 12f, muted = true))
        b.addView(sw("Include API keys in the file (keep the file private)", includeKeys) { includeKeys = it })
        b.addView(UiKit.button(this, "Create backup file") { export.launch("jarvis-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".json") })
        b.addView(UiKit.button(this, "Restore from backup file") { import.launch(arrayOf("application/json", "*/*")) })
        b.addView(UiKit.button(this, "Create Encrypted Vault (.jarvisbak)") {
            promptPassphrase("Encrypt Vault Backup", "Enter a passphrase (8+ characters) to AES-256 encrypt this backup:") { pass ->
                pendingPassphrase = pass
                encryptedExportMode = true
                export.launch("ultron-vault-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".jarvisbak")
            }
        })
        b.addView(UiKit.button(this, "Restore Encrypted Vault (.jarvisbak)") {
            promptPassphrase("Unlock Vault Backup", "Enter the passphrase used to create this encrypted vault:", minLength = 1) { pass ->
                pendingPassphrase = pass
                encryptedImportMode = true
                import.launch(arrayOf("application/json", "application/octet-stream", "*/*"))
            }
        })
        col.addView(b)

        val h = UiKit.card(this)
        h.addView(UiKit.label(this, "Activity history", 15f, bold = true))
        val lines = ActivityLog.lines(this)
        if (lines.isEmpty()) h.addView(UiKit.label(this, "Nothing yet.", 12f, muted = true))
        val tf = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
        for (l in lines.take(40)) h.addView(UiKit.label(this, tf.format(Date(l.substringBefore('|').toLongOrNull() ?: 0L)) + "  " + l.substringAfter('|'), 12f, muted = true))
        if (lines.isNotEmpty()) h.addView(UiKit.button(this, "Clear history") { ActivityLog.clear(this); render() })
        col.addView(h)
    }

    private var pendingPassphrase: String? = null
    private var encryptedExportMode = false
    private var encryptedImportMode = false

    private fun promptPassphrase(title: String, message: String, minLength: Int = com.jarvis.assistant.security.LocalVaultCrypto.MIN_PASSPHRASE, onDone: (String) -> Unit) {
        val input = android.widget.EditText(this).apply {
            hint = "Passphrase"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setView(input)
            .setPositiveButton("Continue") { _, _ ->
                val p = input.text?.toString().orEmpty()
                if (p.length < minLength) Toast.makeText(this, "Use at least $minLength characters", Toast.LENGTH_SHORT).show()
                else onDone(p)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- backup: every jarvis_* preference file (the encrypted key file is skipped unless the user asks) + plugin files
    private fun isAllowedPrefFile(name: String): Boolean =
        (name.startsWith("jarvis_") || name == packageName + "_preferences") &&
            !name.startsWith("jarvis_secure") &&
            name != "jarvis_activity" &&
            !name.contains("/") &&
            !name.contains("..")

    private fun isSensitivePrefKey(key: String): Boolean =
        (key.contains("api", true) && key.contains("key", true)) ||
            key.equals("token", true) ||
            key.startsWith("key_") ||
            key.contains("secret", true) ||
            key.contains("password", true)

    private fun prefFiles(): List<String> {
        val dir = File(applicationInfo.dataDir, "shared_prefs")
        return (dir.listFiles() ?: emptyArray()).map { it.name.removeSuffix(".xml") }.filter(::isAllowedPrefFile)
    }

    private fun buildBackupPayload(): JSONObject {
        val root = JSONObject().put("app", "JARVIS").put("version", 1)
        val prefs = JSONObject()
        for (name in prefFiles()) {
            val o = JSONObject()
            for ((k, v) in getSharedPreferences(name, Context.MODE_PRIVATE).all) {
                if (!includeKeys && !encryptedExportMode && isSensitivePrefKey(k)) continue
                val t = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; else -> "s" }
                o.put(k, JSONObject().put("t", t).put("v", v.toString()))
            }
            prefs.put(name, o)
        }
        root.put("prefs", prefs)
        if (includeKeys || encryptedExportMode) {
            val keys = JSONObject()
            for (p in com.jarvis.assistant.ai.AiProvider.values()) keys.put(p.id, com.jarvis.assistant.ai.AiSettings.key(this, p))
            root.put("keys", keys)
        }
        val jva = JSONArray()
        File(filesDir, "jva").listFiles()?.filter { it.isFile && it.name.endsWith(".jva", ignoreCase = true) }?.forEach { jva.put(it.readText()) }
        root.put("plugins", jva)
        return root
    }

    private fun doExport(uri: Uri) {
        val enc = encryptedExportMode
        val pass = pendingPassphrase
        encryptedExportMode = false
        pendingPassphrase = null
        try {
            val root = buildBackupPayload()
            val outBytes = if (enc && !pass.isNullOrEmpty()) {
                com.jarvis.assistant.security.LocalVaultCrypto.encryptPayload(root.toString(), pass).toString().toByteArray(Charsets.UTF_8)
            } else {
                root.toString().toByteArray(Charsets.UTF_8)
            }
            contentResolver.openOutputStream(uri)?.use { it.write(outBytes) }
            ActivityLog.add(this, if (enc) "Encrypted vault backup created" else "Backup created")
            Toast.makeText(this, if (enc) "Encrypted Vault saved" else "Backup saved", Toast.LENGTH_LONG).show()
        } catch (e: Exception) { Toast.makeText(this, "Backup failed: " + e.message, Toast.LENGTH_LONG).show() }
    }

    private fun doImport(uri: Uri) {
        val enc = encryptedImportMode
        val pass = pendingPassphrase
        encryptedImportMode = false
        pendingPassphrase = null
        try {
            val raw = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: return
            val jsonStr = if (enc || JSONObject(raw).has("ct")) {
                val p = pass ?: run { Toast.makeText(this, "Use Restore Encrypted Vault to unlock this file", Toast.LENGTH_LONG).show(); return }
                com.jarvis.assistant.security.LocalVaultCrypto.decryptPayload(JSONObject(raw), p)
                    ?: run { Toast.makeText(this, "Wrong passphrase or invalid encrypted vault", Toast.LENGTH_LONG).show(); return }
            } else raw
            val root = JSONObject(jsonStr)
            if (root.optString("app") != "JARVIS") { Toast.makeText(this, "That is not a ULTRON backup", Toast.LENGTH_LONG).show(); return }
            AlertDialog.Builder(this).setTitle("Restore this backup?").setMessage("Your current settings will be replaced. The app should be reopened afterwards.")
                .setPositiveButton("Restore") { _, _ ->
                    val prefs = root.optJSONObject("prefs") ?: JSONObject()
                    for (name in prefs.keys()) {
                        if (!isAllowedPrefFile(name)) continue
                        val e = getSharedPreferences(name, Context.MODE_PRIVATE).edit()
                        val o = prefs.optJSONObject(name) ?: continue
                        for (k in o.keys()) {
                            val x = o.optJSONObject(k) ?: continue
                            val v = x.optString("v")
                            when (x.optString("t")) { "b" -> e.putBoolean(k, v.toBoolean()); "i" -> e.putInt(k, v.toIntOrNull() ?: 0); "l" -> e.putLong(k, v.toLongOrNull() ?: 0L); "f" -> e.putFloat(k, v.toFloatOrNull() ?: 0f); else -> e.putString(k, v) }
                        }
                        e.commit()
                    }
                    root.optJSONObject("keys")?.let { ks -> for (p in com.jarvis.assistant.ai.AiProvider.values()) ks.optString(p.id).takeIf { it.isNotBlank() }?.let { com.jarvis.assistant.ai.AiSettings.setKey(this, p, it) } }
                    root.optJSONArray("plugins")?.let { a -> for (i in 0 until a.length()) com.jarvis.assistant.pro.JvaPlugins.install(this, a.getString(i)) }
                    ActivityLog.add(this, "Backup restored")
                    Toast.makeText(this, "Restored. Close and reopen ULTRON.", Toast.LENGTH_LONG).show()
                }.setNegativeButton("Cancel", null).show()
        } catch (e: Exception) { Toast.makeText(this, "Restore failed: " + e.message, Toast.LENGTH_LONG).show() }
    }
}
