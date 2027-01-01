package com.jarvis.assistant.pinky

import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.CheckBox
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkManager
import com.jarvis.assistant.ai.AiProvider
import com.jarvis.assistant.ai.AiSettings
import com.jarvis.assistant.ai.SecureStore
import com.jarvis.assistant.ui.part12.UiKit
import com.jarvis.assistant.util.ThemeManager
import com.jarvis.assistant.vision.ReplayScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

class PinkyActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val page = UiKit.page(this,"Pinky · Scheduled apps")
        val cfg = PinkyWork.config(this)
        val selected = cfg?.let { PinkyWork.packages(it).toMutableMap() } ?: mutableMapOf<String,String>()
        fun note(text: String) = UiKit.label(this,text,14f).also { page.addView(it) }
        val status = note(if (cfg == null) "Not paired" else "Saved · ${selected.size} apps. Test to check availability.")
        note("1. Install Pinky for Android. In Pinky, enable Background screen and pair Wireless debugging. Check it again after a restart or Wi-Fi change.")
        page.addView(UiKit.button(this,"Open or get Pinky") {
            val intent = packageManager.getLaunchIntentForPackage("app.pinky.companion")
                ?: Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/DIYgod/pinky/releases/latest"))
            runCatching { startActivity(intent) }.onFailure { status.text = "Open github.com/DIYgod/pinky/releases in your browser." }
        })
        note("2. Pinky → Settings → Agents on this phone → Let agents connect. Copy the command and paste it here. Only the local token is stored. Never paste it in chat.")
        val secret = UiKit.input(this,if (cfg==null) "Pinky command or token" else "Blank keeps saved token",secret=true)
        secret.isSaveEnabled = false
        secret.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        page.addView(secret)
        note("3. Choose apps. New scheduled tasks naming these apps use Pinky. ULTRON sends your task and visible screen text from those apps to your configured Gemini service. A result excerpt is kept in encrypted history. Pinky may ask for approval.")
        val selection = note(selected.values.joinToString().ifEmpty { "No apps selected" })
        page.addView(UiKit.button(this,"Choose apps") {
            val pm = packageManager
            val choices = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }.filterNot { it.first in setOf(packageName,"app.pinky.companion") || ReplayScreen.restrictedPackage(it.first) }
                .sortedBy { it.second.lowercase() }
            val checked = BooleanArray(choices.size) { choices[it].first in selected }
            AlertDialog.Builder(this).setTitle("Allowed apps")
                .setMultiChoiceItems(choices.map { it.second + "\n" + it.first }.toTypedArray(),checked) { _,i,on -> checked[i]=on }
                .setPositiveButton("Use selection") { _,_ ->
                    selected.clear()
                    choices.forEachIndexed { i,pair -> if (checked[i]) selected[pair.first]=pair.second }
                    selection.text = selected.values.joinToString().ifEmpty { "No apps selected" }
                }.setNegativeButton("Cancel",null).show()
        })
        val viewOnly = CheckBox(this).apply {
            text = "Read-only mode (recommended for checking posts)"
            setTextColor(UiKit.primary(this@PinkyActivity))
            isChecked = cfg?.optBoolean("readOnly",true) ?: true
        }
        page.addView(viewOnly)
        note("With read-only off, scheduled actions can send or publish under Pinky’s rules. Only schedule trusted instructions. Approve ULTRON in Pinky during the first test. Changing access requires scheduling affected tasks again.")
        val result = note("")
        val connect = UiKit.button(this,"Test connection and save") {}
        page.addView(connect)
        connect.setOnClickListener {
            val key = if (secret.text.isBlank()) cfg?.optString("token").orEmpty() else PinkyClient.parseToken(secret.text.toString())
            secret.text.clear()
            val apps = selected.toMap()
            val ro = viewOnly.isChecked
            if (key.isBlank() || apps.isEmpty()) { result.text = "Enter a token and select apps."; return@setOnClickListener }
            if (AiSettings.key(this,AiProvider.GEMINI).isBlank()) { result.text = "Set your Gemini key in ULTRON."; return@setOnClickListener }
            connect.isEnabled=false
            result.text="Connecting… Check Pinky for an approval request."
            lifecycleScope.launch {
                val issue = withContext(Dispatchers.IO) {
                    try {
                        PinkyClient(key).use { it.open(apps.keys,ro,true); it.done=true }
                        ""
                    } catch (e: PinkyProblem) { e.message ?: "Pairing failed." }
                    catch (_: Exception) { "Cannot reach Pinky. Check Agents on this phone and the local token." }
                }
                connect.isEnabled=true
                if (issue.isNotEmpty()) { result.text=issue; return@launch }
                val same = cfg!=null && cfg.optString("token")==key && cfg.optBoolean("readOnly")==ro && PinkyWork.packages(cfg)==apps
                val next = JSONObject().put("token",key).put("apps",JSONObject(apps)).put("readOnly",ro)
                    .put("generation",if (same) cfg!!.getString("generation") else UUID.randomUUID().toString())
                if (SecureStore.put(this@PinkyActivity,PinkyWork.CONFIG,next.toString())) {
                    android.widget.Toast.makeText(this@PinkyActivity,"Connected. Locked operation still requires a device test.",android.widget.Toast.LENGTH_LONG).show()
                    recreate()
                } else result.text="Encrypted storage unavailable."
            }
        }
        if (Build.VERSION.SDK_INT >= 31 && !(getSystemService(ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()) {
            page.addView(UiKit.button(this,"Allow exact alarms") {
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) }
            })
        }
        page.addView(UiKit.button(this,"Stop queued and running Pinky tasks") {
            WorkManager.getInstance(this).cancelAllWorkByTag(PinkyWork.TAG)
            result.text="Stop requested. Check Pinky for any action already in progress."
        })
        page.addView(UiKit.button(this,"Disconnect and clear results") {
            WorkManager.getInstance(this).cancelAllWorkByTag(PinkyWork.TAG)
            SecureStore.put(this,PinkyWork.CONFIG,"")
            SecureStore.put(this,PinkyWork.HISTORY,"")
            finish()
        })
        note("Recent results")
        note(SecureStore.get(this,PinkyWork.HISTORY).ifBlank { "No runs yet." })
    }
}
