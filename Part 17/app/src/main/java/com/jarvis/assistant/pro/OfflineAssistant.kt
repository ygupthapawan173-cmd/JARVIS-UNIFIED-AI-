package com.jarvis.assistant.pro

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.jarvis.assistant.audio.VoskModelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Offline Mode: local Telugu and English commands that work with NO internet, using the
 * on-device Vosk model and the phone's own text-to-speech. It is used automatically when you say the
 * wake word while the phone is offline, and can be tried from Settings > Pro Capabilities.
 */
object OfflineAssistant {

    private const val TAG = "OfflineAssistant"
    private const val PREFS = "jarvis_offline"

    private val NUMBER_WORDS = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "ten" to 10, "fifteen" to 15, "twenty" to 20, "thirty" to 30, "forty" to 40, "sixty" to 60
    )

    private val APP_WORDS = listOf(
        "camera", "settings", "chrome", "youtube", "maps", "gallery", "photos", "calculator",
        "contacts", "phone", "messages", "clock", "files", "gmail", "facebook", "instagram",
        "telegram", "spotify", "browser", "email", "music"
    )

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", enabled).apply()
    }

    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun telugu() = TeluguCommands.preferred(
        com.jarvis.assistant.JarvisApp.instance.preferences.language, Locale.getDefault().language)

    /** True when a wake word should start the offline helper instead of the (internet) Gemini session. */
    fun shouldUseOffline(context: Context): Boolean =
        isEnabled(context) && !isOnline(context) && (VoskModelManager.model != null || (telugu() && android.os.Build.VERSION.SDK_INT >= 31))

    private fun grammar(): String {
        val phrases = ArrayList<String>()
        phrases += listOf(
            "flashlight on", "flashlight off", "torch on", "torch off",
            "what time is it", "what is the time", "what is the date", "tell me the time", "today date",
            "battery", "battery level", "storage", "free storage",
            "notes", "my notes", "todo", "my todos",
            "volume up", "volume down", "mute",
            "go home", "stop", "cancel", "timer one hour",
            "driving mode on", "driving mode off"
        )
        for (app in APP_WORDS) phrases += "open $app"
        for (word in NUMBER_WORDS.keys) phrases += "timer $word minutes"
        phrases += "[unk]"
        val arr = JSONArray()
        phrases.forEach { arr.put(it) }
        return arr.toString()
    }

    /** Listens once (about 7 seconds), runs the command, speaks the answer, then calls onDone. */
    fun listenOnce(context: Context, onDone: () -> Unit) {
        val app = context.applicationContext
        if (telugu()) {
            TeluguCommands.listen(app) { phrase ->
                if (phrase == null) listenVosk(app, onDone)
                else {
                    val reply = runCatching { handle(app, phrase) }.getOrDefault("ఆ పని చేయలేకపోయాను.")
                    speak(app, reply, onDone)
                }
            }
        } else listenVosk(app, onDone)
    }

    private fun listenVosk(app: Context, onDone: () -> Unit) {
        val model = VoskModelManager.model
        if (model == null) {
            speak(app, "The offline voice model is not ready yet.") { onDone() }
            return
        }
        val service: SpeechService
        try {
            val recognizer = Recognizer(model, 16000.0f, grammar())
            service = SpeechService(recognizer, 16000.0f)
        } catch (e: Exception) {
            Log.w(TAG, "cannot start offline listening: " + e.message)
            speak(app, "I could not start listening.") { onDone() }
            return
        }
        var finished = false
        fun finish(text: String?) {
            if (finished) return
            finished = true
            try {
                service.stop()
                service.shutdown()
            } catch (e: Exception) {
                Log.w(TAG, "stop failed: " + e.message)
            }
            if (text == null || text.isBlank()) {
                speak(app, "I did not catch that.") { onDone() }
            } else {
                val reply = runCatching { handle(app, text) }.getOrDefault("Could not run that command.")
                speak(app, reply) { onDone() }
            }
        }
        service.startListening(object : RecognitionListener {
            override fun onPartialResult(hypothesis: String?) {}

            override fun onResult(hypothesis: String?) {
                val text = try { JSONObject(hypothesis ?: "{}").optString("text", "") } catch (e: Exception) { "" }
                if (text.isNotBlank() && text != "[unk]") finish(text)
            }

            override fun onFinalResult(hypothesis: String?) {
                val text = try { JSONObject(hypothesis ?: "{}").optString("text", "") } catch (e: Exception) { "" }
                finish(if (text == "[unk]") "" else text)
            }

            override fun onError(exception: Exception?) {
                finish("")
            }

            override fun onTimeout() {
                finish("")
            }
        }, 7000)
    }

    /** Runs a recognised phrase (English or Telugu) and returns the sentence to speak back. */
    fun handle(context: Context, phrase: String): String {
        val parsed = TeluguCommands.parse(phrase)
        val te = parsed != null
        if (parsed == null && (phrase.isBlank() || phrase.any { it in '\u0C00'..'\u0C7F' }))
            return "మళ్లీ చెప్పు. ఉదాహరణకు, బ్యాటరీ ఎంత ఉంది?"
        val text = parsed ?: phrase.lowercase(Locale.ROOT).trim()
        if (text in setOf("notes","my notes","todo","my todos") || text.startsWith("open ") ||
            text.startsWith("call ") || text.startsWith("timer") || text.contains("note") || text.contains("todo")) {
            val guard = context.getSystemService(android.app.KeyguardManager::class.java)
            if (guard?.isDeviceLocked != false) return if (te) "ముందు ఫోన్ అన్‌లాక్ చేయి." else "Unlock the phone first."
        }
        val reply = when {
            text == "stop" || text == "cancel" || text == "go home" -> {
                if (text == "go home") {
                    if (launch(context, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)))
                        "Going home." else "Could not open Home."
                } else {
                    halt(context)
                    "Stopped."
                }
            }
            text.contains("flashlight") || text.contains("torch") || text.contains("టార్చ్") -> {
                val enabled = wantsEnabled(text) ?: return if (te) "టార్చ్ మార్చలేదు." else "I left the flashlight unchanged."
                torch(context, enabled)
            }
            text.startsWith("timer") -> timer(context, text)
            text.contains("time") || text.contains("టైం") || text.contains("సమయం") ->
                (if (te) "ఇప్పుడు " else "It is ") + SimpleDateFormat("h:mm a", Locale.US).format(Date()) + "."
            text.contains("date") || text.contains("తేదీ") ->
                SimpleDateFormat("EEEE, d MMMM yyyy", if (te) Locale.forLanguageTag("te-IN") else Locale.US).format(Date()) + "."
            text.contains("battery") || text.contains("బ్యాటరీ") -> {
                val b = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                if (level >= 0 && scale > 0) {
                    val pct = level * 100 / scale
                    if (te) "బ్యాటరీ $pct శాతం ఉంది." else "Battery is at $pct percent."
                } else if (te) "బ్యాటరీ వివరాలు అందలేదు." else "I could not read the battery."
            }
            text.contains("storage") -> {
                val stat = android.os.StatFs(android.os.Environment.getDataDirectory().path)
                val freeGb = stat.availableBytes / (1024.0 * 1024.0 * 1024.0)
                String.format(Locale.US, if (te) "%.1f జీబీ ఖాళీ ఉంది." else "%.1f GB of storage is free.", freeGb)
            }
            text.contains("driving mode") -> {
                val on = wantsEnabled(text) ?: return if (te) "డ్రైవింగ్ మోడ్ మార్చలేదు." else "I left driving mode unchanged."
                SafetyGuard.setDrivingMode(context, on)
                if (on) "Driving mode turned on." else "Driving mode turned off."
            }
            text.contains("note") || text.contains("నోట్స్") -> {
                val notes = com.jarvis.assistant.automation.features.ProductivityStore.load(
                    com.jarvis.assistant.automation.features.ProductivityStore.NOTE
                )
                if (notes.length() == 0) "No offline notes saved yet."
                else (0 until minOf(notes.length(), 3)).joinToString("; ") {
                    notes.optJSONObject(it)?.optString("text").orEmpty()
                }.let { "Latest notes: $it." }
            }
            text.contains("todo") -> {
                val todos = com.jarvis.assistant.automation.features.ProductivityStore.load(
                    com.jarvis.assistant.automation.features.ProductivityStore.TODO
                )
                val open = (0 until todos.length()).mapNotNull { todos.optJSONObject(it) }
                    .filter { !it.optBoolean("done", false) }
                if (open.isEmpty()) "All to-do items are clear."
                else "You have ${open.size} open tasks, starting with: ${open.first().optString("text")}."
            }
            quickMath(text) != null -> quickMath(text)!!
            text.startsWith("volume") || text == "mute" -> volume(context, text)
            text.startsWith("call ") -> {
                val digits = text.removePrefix("call ").trim().filter { it.isDigit() || it == '+' }
                if (digits.length >= 3) {
                    launch(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits")))
                    "Opening dialer for $digits."
                } else {
                    launch(context, Intent(Intent.ACTION_DIAL))
                    "Opening phone dialer."
                }
            }
            text.startsWith("open ") -> openApp(context, text.removePrefix("open ").trim())
            else -> "Offline mode understands flashlight, time, date, battery, storage, notes, to-dos, quick math, driving mode, volume, timer, and opening apps."
        }
        if (!te) return reply
        return when (reply) {
            "Flashlight on." -> "టార్చ్ ఆన్ చేశాను."
            "Flashlight off." -> "టార్చ్ ఆఫ్ చేశాను."
            "Volume up." -> "వాల్యూమ్ పెంచాను."
            "Volume down." -> "వాల్యూమ్ తగ్గించాను."
            "Muted." -> "మ్యూట్ చేశాను."
            "Stopped." -> "ఆపేశాను."
            "Okay." -> "సరే."
            "Going home." -> "హోమ్‌కి వెళ్తున్నాను."
            "No offline notes saved yet." -> "నోట్స్ ఏవీ లేవు."
            "All to-do items are clear." -> "పెండింగ్ పనులు లేవు."
            else -> when {
                reply.startsWith("Opening ") -> "${reply.removePrefix("Opening ").trimEnd('.')} తెరుస్తున్నాను."
                reply.startsWith("Timer set for ") -> "${text.split(" ")[1]} నిమిషాలకు టైమర్ పెట్టాను."
                reply.startsWith("Latest notes: ") -> "నీ నోట్స్ " + reply.substringAfter(": ")
                reply.startsWith("You have ") -> "పెండింగ్ పనులు ${reply.split(" ")[2]}. మొదటి పని " + reply.substringAfter(": ")
                reply.startsWith("I could not") -> "ఆ పని చేయలేకపోయాను."
                else -> reply
            }
        }
    }

    /** True switches on, false switches off, null leaves the control unchanged. */
    internal fun wantsEnabled(text: String): Boolean? {
        if (Regex("(?i)(\\bdon't\\b|\\bdo not\\b|\\bnever\\b|చేయకు|వద్దు)").containsMatchIn(text)) return null
        val off = Regex("(?i)(\\boff\\b|ఆఫ్|ఆపు|బంద్)").findAll(text).lastOrNull()?.range?.first ?: -1
        val on = Regex("(?i)(\\bon\\b|ఆన్)").findAll(text).lastOrNull()?.range?.first ?: -1
        return when {
            off >= 0 && on >= 0 -> on > off
            off >= 0 -> false
            else -> true
        }
    }

    private fun halt(context: Context) {
        com.jarvis.assistant.ai.GoalEngine.cancel()
        runCatching { com.jarvis.assistant.automation.agent.AgentTaskEngine.requestCancellation() }
        runCatching {
            context.startService(
                Intent(context, com.jarvis.assistant.background.JarvisConversationService::class.java)
                    .setAction(com.jarvis.assistant.background.JarvisConversationService.ACTION_STOP_ALL)
            )
        }
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching { com.jarvis.assistant.ai.GoalWork.command(context.applicationContext, "stop") }
        }
    }

    internal fun quickMath(text: String): String? {
        val m = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(?:\\+|plus|minus|-|\\*|times|x|/|divided by)\\s*(-?\\d+(?:\\.\\d+)?)").find(text)
            ?: return null
        val a = m.groupValues[1].toDoubleOrNull() ?: return null
        val b = m.groupValues[2].toDoubleOrNull() ?: return null
        val raw = m.value
        val res = when {
            raw.contains("+") || raw.contains("plus") -> a + b
            raw.contains("minus") || raw.contains(" - ") || Regex("\\d\\s*-\\s*\\d").containsMatchIn(raw) -> a - b
            raw.contains("*") || raw.contains("times") || raw.contains(" x ") -> a * b
            raw.contains("/") || raw.contains("divided by") -> if (b == 0.0) return "Cannot divide by zero." else a / b
            else -> return null
        }
        val formatted = if (res % 1.0 == 0.0) res.toLong().toString() else String.format(Locale.US, "%.2f", res)
        return "The answer is $formatted."
    }

    private fun launch(context: Context, intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun torch(context: Context, on: Boolean): String {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull { cid ->
                val c = cm.getCameraCharacteristics(cid)
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
            if (id == null) {
                "This phone has no flashlight."
            } else {
                cm.setTorchMode(id, on)
                if (on) "Flashlight on." else "Flashlight off."
            }
        } catch (e: Exception) {
            "I could not control the flashlight."
        }
    }

    private fun volume(context: Context, text: String): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return when {
            text == "mute" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                "Muted."
            }
            text.endsWith("up") -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "Volume up."
            }
            else -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "Volume down."
            }
        }
    }

    private fun timer(context: Context, text: String): String {
        val seconds = if (text.contains("hour")) {
            3600
        } else {
            val word = text.split(" ").firstOrNull { NUMBER_WORDS.containsKey(it) }
            (NUMBER_WORDS[word] ?: text.split(" ").getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..1440 } ?: 0) * 60
        }
        if (seconds <= 0) return "How long should the timer be?"
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        }
        return if (launch(context, intent)) "Timer set for " + (seconds / 60) + " minutes." else "I could not set the timer."
    }

    private fun openApp(context: Context, name: String): String {
        val special: Intent? = when (name) {
            "settings" -> Intent(Settings.ACTION_SETTINGS)
            "camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "phone" -> Intent(Intent.ACTION_DIAL)
            "messages" -> Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
            "maps" -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q="))
            "browser" -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com"))
            else -> null
        }
        if (special != null && launch(context, special)) return "Opening $name."

        val pm = context.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = pm.queryIntentActivities(main, PackageManager.MATCH_ALL).firstOrNull {
            it.loadLabel(pm).toString().lowercase(Locale.ROOT).contains(name)
        }
        if (match != null) {
            val intent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            if (intent != null && launch(context, intent)) return "Opening $name."
        }
        return "I could not find $name on this phone."
    }

    // ------------------------------------------------------------------ speaking

    private var tts: TextToSpeech? = null

    private fun speak(context: Context, text: String, onDone: () -> Unit) {
        var ready = false
        var completed = false
        fun done() {
            if (completed) return
            completed = true
            try { tts?.shutdown() } catch (e: Exception) { /* ignore */ }
            tts = null
            onDone()
        }
        val engine = TextToSpeech(context.applicationContext) { status ->
            if (status != TextToSpeech.SUCCESS) {
                done()
                return@TextToSpeech
            }
            ready = true
            val t = tts
            if (t == null) {
                done()
                return@TextToSpeech
            }
            val locale = if (text.any { it in '\u0C00'..'\u0C7F' }) Locale.forLanguageTag("te-IN") else Locale.US
            if (t.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) t.language = Locale.US
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) { done() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { done() }
            })
            t.speak(com.jarvis.assistant.ultron.UltronPersonality.spoken(text), TextToSpeech.QUEUE_FLUSH, null, "jarvis_offline")
        }
        tts = engine
        // Safety net: never leave the engine open if speaking stalls.
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (!ready || !completed) done() }, 12_000L)
    }
}
