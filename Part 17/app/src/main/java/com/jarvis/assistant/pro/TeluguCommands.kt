package com.jarvis.assistant.pro

import android.content.Context
import android.content.Intent
import android.os.*
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

internal object TeluguCommands {
    private val commands = mapOf(
        "సమయం" to "time", "టైం" to "time", "టైమ్" to "time", "ఎన్ని గంటలు" to "time",
        "టైం ఎంత" to "time", "టైమ్ ఎంత" to "time", "సమయం ఎంత" to "time", "ఇప్పుడు టైం ఎంత" to "time",
        "తేదీ" to "date", "ఈరోజు తేదీ" to "date", "ఈ రోజు తేదీ" to "date", "ఇవాళ తేదీ ఎంత" to "date",
        "బ్యాటరీ" to "battery", "బ్యాటరీ ఎంత" to "battery", "బ్యాటరీ ఎంత ఉంది" to "battery",
        "ఛార్జింగ్ ఎంత ఉంది" to "battery", "స్టోరేజ్" to "storage", "స్టోరేజ్ ఎంత ఉంది" to "storage",
        "వాల్యూమ్ పెంచు" to "volume up", "సౌండ్ పెంచు" to "volume up",
        "వాల్యూమ్ తగ్గించు" to "volume down", "సౌండ్ తగ్గించు" to "volume down",
        "మ్యూట్" to "mute", "మ్యూట్ చెయ్" to "mute",
        "టార్చ్ ఆన్" to "torch on", "టార్చ్ ఆఫ్" to "torch off", "టార్చ్ ఆపు" to "torch off",
        "ఫ్లాష్ లైట్ ఆన్" to "torch on", "ఫ్లాష్ లైట్ ఆఫ్" to "torch off",
        "లైట్ ఆన్" to "torch on", "లైట్ ఆఫ్" to "torch off",
        "హోమ్ కి వెళ్ళు" to "go home", "ఆపు" to "stop", "రద్దు" to "cancel",
        "నా నోట్స్" to "notes", "నా పనులు" to "todo", "నోట్స్ చదువు" to "notes"
    )
    private val apps = mapOf("కెమెరా" to "camera", "సెట్టింగ్స్" to "settings", "క్రోమ్" to "chrome",
        "యూట్యూబ్" to "youtube", "మ్యాప్స్" to "maps", "క్యాలెండర్" to "calendar",
        "వాట్సాప్" to "whatsapp", "క్యాలిక్యులేటర్" to "calculator", "జీమెయిల్" to "gmail")
    private val minutes = mapOf("ఒక" to 1, "రెండు" to 2, "మూడు" to 3, "నాలుగు" to 4, "ఐదు" to 5,
        "పది" to 10, "పదిహేను" to 15, "ఇరవై" to 20, "ముప్పై" to 30)
    private val timer = Regex("""(?:టైమర్ )?(\S+) (?:నిమిషాలు|నిమిషాల|నిమిషాలకు|నిమిషం)(?: టైమర్)?(?: పెట్టు| సెట్)?""")
    fun preferred(language: String, locale: String): Boolean =
        language.contains("Telugu",true) || language.contains("తెలుగు") || language == "te" ||
            language.startsWith("te-", true) || (language.equals("Auto",true) && locale == "te")

    fun parse(input: String): String? {
        val q = input.trim().trimEnd('?','!','.', '।').replace(Regex("\\s+")," ")
            .removePrefix("అల్ట్రాన్ ").removePrefix("అల్ట్రన్ ").removePrefix("దయచేసి ").removeSuffix(" చెప్పు")
            .replace(Regex(" (చెయ్యి|చేయి|చెయ్|చేయ్)$"), "")
        commands[q]?.let { return it }
        if (q.endsWith(" తెరువు") || q.endsWith(" ఓపెన్")) {
            val app = q.substringBeforeLast(' ')
            apps[app]?.let { return "open $it" }
        }
        if ("టైమర్" in q) {
            val first = timer.matchEntire(q)?.groupValues?.get(1) ?: return null
            val value = minutes[first] ?: first.toIntOrNull() ?: return null
            if (value in 1..1440) return "timer $value minutes"
        }
        return null
    }

    fun pauseMs(telugu: Boolean, voicedFrames: Int, interrupted: Boolean): Long = when {
        interrupted -> 520L
        telugu && voicedFrames >= 25 -> 610L
        voicedFrames in 5..18 -> 380L
        else -> 450L
    }

    /** A single on-device recognition session, never a network recognizer. */
    fun listen(context: Context, onText: (String?) -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        handler.post {
            if (Build.VERSION.SDK_INT < 31 || !runCatching {
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
                }.getOrDefault(false)) {
                onText(null)
                return@post
            }
            val recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull()
            if (recognizer == null) {
                onText(null)
                return@post
            }
            var ended = false
            fun finish(text: String?) {
                if (ended) return
                ended = true
                handler.removeCallbacksAndMessages(null)
                runCatching { recognizer.destroy() }
                onText(text)
            }
            try {
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                    override fun onError(error: Int) = finish(if (error in listOf(12,13,5,9)) null else "")
                    override fun onResults(results: Bundle?) {
                        finish(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty())
                    }
                })
                handler.postDelayed({ finish("") }, 9000L)
                recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "te-IN")
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                })
            } catch (_: Exception) { finish(null) }
        }
    }
}
