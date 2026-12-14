package com.jarvis.assistant.myra.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.myra.profile.AndroidMyraProfileStorage
import com.jarvis.assistant.myra.profile.MyraPersona
import com.jarvis.assistant.myra.profile.MyraCredentialStore
import com.jarvis.assistant.myra.voice.MyraConnectionProbe
import com.jarvis.assistant.myra.profile.MyraProfile
import com.jarvis.assistant.myra.profile.MyraProfileRepository
import com.jarvis.assistant.myra.profile.MyraVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Independent profile workspace. Navigation does not switch microphone ownership. */
class MyraWorkspaceDialog : DialogFragment() {
    private val languages = listOf("te-IN", "en-IN", "hi-IN", "auto")
    private var loaded: MyraProfile? = null
    private var busy = false
    private var draft: Bundle? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        draft = savedInstanceState?.getBundle("myra_draft")
    }

    private lateinit var model: EditText
    private lateinit var persona: Spinner
    private lateinit var voice: Spinner
    private lateinit var language: Spinner
    private lateinit var continuous: CheckBox
    private lateinit var enableVoice: CheckBox
    private lateinit var save: Button
    private lateinit var status: TextView
    private lateinit var keyInput: EditText
    private lateinit var keyStatus: TextView
    private lateinit var keySave: Button
    private lateinit var keyClear: Button
    private lateinit var testLive: Button
    private lateinit var testStatus: TextView

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val ctx = requireContext()
        val root = ScrollView(ctx).apply { isFillViewport = true }
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(24))
        }
        root.addView(content, ViewGroup.LayoutParams(-1, -2))
        fun text(value: String, size: Float): TextView = TextView(ctx).apply {
            this.text = value
            textSize = size
        }
        fun label(value: String) {
            content.addView(text(value, 14f).apply { setPadding(0, dp(16), 0, dp(4)) })
        }
        fun selector(values: List<String>): Spinner = Spinner(ctx).apply {
            adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_item, values).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            minimumHeight = dp(48)
            content.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        content.addView(Button(ctx).apply {
            this.text = "Back to JARVIS"
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { if (!busy) dismiss() }
        })
        content.addView(text("MYRA", 32f).apply { gravity = Gravity.CENTER })
        content.addView(text("Independent assistant workspace", 14f).apply { gravity = Gravity.CENTER })
        val orb = View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(76).toFloat()
                colors = intArrayOf(Color.parseColor("#F6C9FF"), Color.parseColor("#A33CBA"), Color.parseColor("#321044"))
                setStroke(dp(2), Color.parseColor("#E8A6FA"))
            }
            contentDescription = "MYRA decorative orb"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        content.addView(orb, LinearLayout.LayoutParams(dp(152), dp(152)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(24)
            bottomMargin = dp(20)
        })
        content.addView(text("Experimental MYRA voice: opt in, save a model and key, then fully restart the app process into standby before starting JARVIS conversation. During MYRA, use the notification Switch to JARVIS action. A completed Hey Jarvis or Stop MYRA voice command returns to standby when supported by the provider. Saying Hey MYRA can start Gemini audio streaming. The connection test does not use the microphone.", 14f))
        status = text("Loading MYRA profile…", 14f)
        content.addView(status)
        label("Live model ID")
        model = EditText(ctx).apply {
            hint = "Enter a supported Gemini Live model ID"
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(android.text.InputFilter.LengthFilter(135))
            minHeight = dp(48)
        }
        content.addView(model, LinearLayout.LayoutParams(-1, -2))
        label("Personality")
        persona = selector(MyraPersona.values().map { it.name })
        persona.contentDescription = "MYRA personality"
        label("Voice")
        voice = selector(MyraVoice.values().map { it.name })
        voice.contentDescription = "MYRA voice"
        label("Conversation language")
        language = selector(listOf("Telugu", "English", "Hindi", "Automatic"))
        language.contentDescription = "MYRA conversation language"
        enableVoice = CheckBox(ctx).apply {
            this.text = "Enable Hey MYRA (send voice to Gemini after verified wake)"
            minHeight = dp(48)
        }
        content.addView(enableVoice)
        continuous = CheckBox(ctx).apply {
            this.text = "Continuous listening preference (future runtime)"
            minHeight = dp(48)
        }
        content.addView(continuous)
        save = Button(ctx).apply {
            this.text = "Save MYRA settings"
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { saveProfile() }
        }
        content.addView(save, LinearLayout.LayoutParams(-1, -2))
        label("MYRA Gemini Live API key")
        keyStatus = text("Checking encrypted key slot…", 14f)
        content.addView(keyStatus)
        keyInput = EditText(ctx).apply {
            hint = "Enter a new MYRA key"
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            filters = arrayOf(android.text.InputFilter.LengthFilter(512))
            isSaveEnabled = false
            minHeight = dp(48)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        content.addView(keyInput, LinearLayout.LayoutParams(-1, -2))
        keySave = Button(ctx).apply {
            this.text = "Save MYRA key"
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { updateKey(false) }
        }
        keyClear = Button(ctx).apply {
            this.text = "Remove MYRA key"
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { updateKey(true) }
        }
        content.addView(keySave)
        content.addView(keyClear)
        testLive = Button(ctx).apply {
            this.text = "Test MYRA Live connection (no mic)"
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { testConnection() }
        }
        testStatus = text("Connection not tested", 14f)
        content.addView(testLive)
        content.addView(testStatus)
        setControls(false)
        return root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val repository = repository()
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { repository.load() } }
            val profile = result.getOrNull()
            if (profile == null) {
                status.text = "Unable to load MYRA settings. Reopen to retry."
                return@launch
            }
            loaded = profile
            val d = draft
            model.setText(d?.getString("model") ?: profile.model)
            persona.setSelection((d?.getInt("persona") ?: profile.persona.ordinal).coerceIn(MyraPersona.values().indices))
            voice.setSelection((d?.getInt("voice") ?: profile.voice.ordinal).coerceIn(MyraVoice.values().indices))
            language.setSelection((d?.getInt("language") ?: languages.indexOf(profile.language)).coerceIn(languages.indices))
            enableVoice.isChecked = d?.getBoolean("enable_voice") ?: profile.enabled
            continuous.isChecked = d?.getBoolean("continuous") ?: profile.continuousListening
            draft = null
            status.text = "Profile loaded · voice inactive"
            val store = MyraCredentialStore(requireContext())
            val keyResult = withContext(Dispatchers.IO) { runCatching { store.read() != null } }
            keyStatus.text = keyResult.fold(
                onSuccess = { if (it) "MYRA key stored securely" else "No MYRA key configured" },
                onFailure = { "Encrypted key slot unavailable" }
            )
            setControls(true)
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        dialog?.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (loaded != null && ::model.isInitialized) {
            outState.putBundle("myra_draft", Bundle().apply {
                putString("model", model.text.toString())
                putInt("persona", persona.selectedItemPosition)
                putInt("voice", voice.selectedItemPosition)
                putInt("language", language.selectedItemPosition)
                putBoolean("enable_voice", enableVoice.isChecked)
                putBoolean("continuous", continuous.isChecked)
            })
        } else draft?.let { outState.putBundle("myra_draft", it) }
        super.onSaveInstanceState(outState)
    }

    private fun saveProfile() {
        val current = loaded ?: return
        if (busy) return
        val candidate = current.copy(
            enabled = enableVoice.isChecked,
            persona = MyraPersona.values()[persona.selectedItemPosition],
            voice = MyraVoice.values()[voice.selectedItemPosition],
            language = languages[language.selectedItemPosition],
            model = model.text.toString().trim(),
            continuousListening = continuous.isChecked
        )
        if (!candidate.valid()) {
            model.error = "Enter a valid model ID"
            return
        }
        model.error = null
        busy = true
        isCancelable = false
        setControls(false)
        val repository = repository()
        viewLifecycleOwner.lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { repository.save(candidate) }.getOrDefault(false) }
            if (ok) loaded = candidate
            status.text = if (ok) "MYRA settings saved · voice inactive" else "Save failed · previous settings retained"
            busy = false
            isCancelable = true
            setControls(true)
        }
    }

    private fun updateKey(clear: Boolean) {
        if (busy || loaded == null) return
        val key = if (clear) "" else keyInput.text.toString().trim()
        if (!clear && !MyraCredentialStore.valid(key)) {
            keyInput.error = "Enter a valid API key"
            return
        }
        keyInput.text.clear()
        busy = true
        isCancelable = false
        setControls(false)
        val store = MyraCredentialStore(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { if (clear) store.clear() else store.save(key) }.getOrDefault(false)
            }
            keyStatus.text = if (!ok) "Key operation failed" else if (clear) "No MYRA key configured" else "MYRA key stored securely"
            busy = false
            isCancelable = true
            setControls(true)
        }
    }

    private fun testConnection() {
        val profile = loaded ?: return
        if (busy) return
        if (profile.model.isBlank()) {
            testStatus.text = "Save the Live model ID first"
            return
        }
        busy = true
        setControls(false)
        testStatus.text = "Testing saved MYRA configuration…"
        val store = MyraCredentialStore(requireContext())
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val key = runCatching { store.read() }.getOrNull()
                    if (key.isNullOrBlank()) "Save a MYRA API key first"
                    else MyraConnectionProbe.check(profile, key)
                }
                testStatus.text = result
            } finally {
                busy = false
                if (view != null) setControls(true)
            }
        }
    }

    private fun setControls(enabled: Boolean) {
        listOf<View>(model, persona, voice, language, enableVoice, continuous, save, keyInput, keySave, keyClear, testLive)
            .forEach { it.isEnabled = enabled }
    }

    private fun repository() = MyraProfileRepository(AndroidMyraProfileStorage(requireContext().applicationContext))
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onDestroyView() {
        loaded = null
        busy = false
        isCancelable = true
        super.onDestroyView()
    }

    companion object {
        const val TAG = "myra_workspace"
    }
}
