package com.jarvis.assistant.background

import com.jarvis.assistant.evolution.Evolution
import com.jarvis.assistant.evolution.Area
import com.jarvis.assistant.evolution.Outcome
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.KeyguardManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.SystemClock
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.VoskModelManager
import org.json.JSONObject
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener as VoskRecognitionListener
import org.vosk.android.SpeechService
import com.jarvis.assistant.audio.AudioPlayer
import com.jarvis.assistant.audio.AudioRecorder
import com.jarvis.assistant.audio.FreshPcmBuffer
import com.jarvis.assistant.audio.VoiceTurnGate
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.network.GeminiLiveWebSocket
import com.jarvis.assistant.network.LiveStreamGuard
import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.DeviceControlRouter
import com.jarvis.assistant.automation.command.JarvisCommand
import com.jarvis.assistant.pro.JvaPlugins
import kotlinx.coroutines.flow.collectLatest
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.PromptGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.Locale

data class JarvisLiveError(
    val title: String,
    val message: String,
    val errorCode: String,
    val actionText: String = "FIX IN SETTINGS"
)

/**
 * Owns the *entire* Jarvis conversation lifecycle: the microphone, the audio
 * player, the Gemini Live WebSocket, the 120-second inactivity timer, and the
 * wake-word standby listener.
 *
 * This intentionally does NOT live inside the Activity/ViewModel. When the
 * user removes the app from Recents (or the screen turns off), Android
 * destroys the Activity and its ViewModel - if the live session lived there,
 * the conversation would die with it. Because everything here is owned by a
 * foreground service instead, the mic stays on and Jarvis keeps talking
 * normally even with the app closed. The Activity/ViewModel only *observes*
 * this service's state through the companion StateFlows below; they never
 * own the audio pipeline.
 */
class JarvisConversationService : Service() {

    companion object {
        const val ACTION_START_CONVERSATION = "com.jarvis.assistant.START_CONVERSATION"
        const val ACTION_STOP_ALL = "com.jarvis.assistant.STOP_ALL"
        const val ACTION_ENTER_STANDBY = "com.jarvis.assistant.ENTER_STANDBY"

        private const val CHANNEL_ID = "jarvis_conversation"
        private const val NOTIFICATION_ID = 41
        private const val INACTIVITY_TIMEOUT_MS = 30 * 60 * 1000L // 30 minutes before standby
        private const val STANDBY_COOLDOWN_MS = 2500L

        @Volatile private var activeInstance: JarvisConversationService? = null

        private val _isSessionOn = MutableStateFlow(false)
        val isSessionOn: StateFlow<Boolean> = _isSessionOn.asStateFlow()

        private val _isStandby = MutableStateFlow(false)
        val isStandby: StateFlow<Boolean> = _isStandby.asStateFlow()

        private val _liveError = MutableStateFlow<JarvisLiveError?>(null)
        val liveError: StateFlow<JarvisLiveError?> = _liveError.asStateFlow()

        fun clearLiveError() {
            _liveError.value = null
        }

        fun setLiveError(error: JarvisLiveError) {
            _liveError.value = error
        }

        private val _conversationState = MutableStateFlow(ConversationState.IDLE)
        val conversationState: StateFlow<ConversationState> = _conversationState.asStateFlow()

        private val _connectionStatus = MutableStateFlow("READY")
        val connectionStatus: StateFlow<String> = _connectionStatus.asStateFlow()

        private val _audioLevel = MutableStateFlow(0f)
        val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

        private val _audioFrequency = MutableStateFlow(com.jarvis.assistant.audio.AudioFrequencyData())
        val audioFrequency: StateFlow<com.jarvis.assistant.audio.AudioFrequencyData> = _audioFrequency.asStateFlow()

        private val _liveUserTranscript = MutableStateFlow("")
        val liveUserTranscript: StateFlow<String> = _liveUserTranscript.asStateFlow()

        private val _liveAssistantResponse = MutableStateFlow("")
        val liveAssistantResponse: StateFlow<String> = _liveAssistantResponse.asStateFlow()

        private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
        val events: SharedFlow<String> = _events.asSharedFlow()

        /** True once a wake word has just brought the conversation back, for a one-off UI toast. */
        private val _wakeEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        val wakeEvents: SharedFlow<Unit> = _wakeEvents.asSharedFlow()

        fun setMicMuted(muted: Boolean) {
            activeInstance?.let { service ->
                service.audioRecorder?.setMuted(muted)
                if (muted) service.startupAudioBuffer?.close()
                service.liveWebSocket?.setMicrophoneMuted(muted)
            }
        }

        fun interruptPlayback() {
            activeInstance?.let { service ->
                if (_conversationState.value == ConversationState.SPEAKING) {
                    Log.i("JarvisService", "Manual interruption: stopping audio playback")
                    service.beginInterruption()
                    service.cancelAllActiveTools()
                    _conversationState.value = ConversationState.LISTENING
                }
            }
        }

        fun retryLiveConnection() {
            val service=activeInstance ?: return
            if (!_isSessionOn.value || _isStandby.value) return
            if(service.liveWebSocket?.retryTransport()==true) return
            if(_connectionStatus.value=="OFFLINE" && _liveError.value!=null) restartSession()
        }

        fun restartSession() {
            com.jarvis.assistant.ultron.UltronBrain.onExplicitRestart()
            activeInstance?.let { service ->
                if (_isSessionOn.value) {
                    service.stopActiveConversation()
                    service.beginActiveConversation()
                }
            }
        }

        val isScreenSharing: StateFlow<Boolean> = com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing

        fun elevateToMediaProjection(): Boolean {
            return activeInstance?.elevateToMediaProjection() == true
        }

        fun demoteFromMediaProjection() {
            activeInstance?.demoteFromMediaProjection()
        }

        fun startScreenCapture(projection: android.media.projection.MediaProjection, metrics: android.util.DisplayMetrics): Boolean {
            val instance = activeInstance ?: run {
                projection.stop()
                return false
            }
            if (liveWebSocketReady(instance).not()) {
                projection.stop()
                return false
            }
            val captureManager = com.jarvis.assistant.vision.ScreenCaptureManager.getInstance()
            captureManager.onStoppedListener = {
                activeInstance?.demoteFromMediaProjection()
            }
            return captureManager.startCapture(projection, metrics) { jpegBytes ->
                val frameInstance = activeInstance ?: return@startCapture
                if (frameInstance.canSendVideoFrame()) {
                    frameInstance.liveWebSocket?.sendMediaChunk(jpegBytes)
                }
            }
        }

        private fun liveWebSocketReady(instance: JarvisConversationService): Boolean =
            _isSessionOn.value && instance.liveWebSocket?.isSessionReady() == true

        fun sendImmediateVideoFrame(jpegBytes: ByteArray) {
            val instance = activeInstance ?: return
            val ws = instance.liveWebSocket ?: return
            // Screen imagery is opt-in. Gemini Live accepts concurrent real-time modalities,
            // including while a response or tool action is in progress.
            if (!com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value ||
                !ws.isSessionReady() || jpegBytes.isEmpty()) return
            ws.sendMediaChunk(jpegBytes)
        }

        /**
         * Front-camera frame from "ULTRON Eyes". Only sent while a live session is ready
         * and only when the user switched Eyes on (CameraEyes controls that).
         */
        fun sendCameraFrame(jpegBytes: ByteArray) {
            val instance = activeInstance ?: return
            val ws = instance.liveWebSocket ?: return
            if (!_isSessionOn.value || !ws.isSessionReady() || jpegBytes.isEmpty()) return
            ws.sendMediaChunk(jpegBytes)
        }

        fun stopScreenCapture() {
            com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().stopCapture()
            activeInstance?.demoteFromMediaProjection()
        }

        /** True while a foreground instance of this service exists in any mode. */
        fun isServiceRunning(): Boolean = activeInstance != null

        fun isSessionReady(): Boolean = activeInstance?.let { liveWebSocketReady(it) } == true

        fun sendTextMessage(text: String): Boolean {
            val instance = activeInstance ?: return false
            val socket = instance.liveWebSocket ?: return false
            if (text.isBlank() || !_isSessionOn.value || !socket.isSessionReady()) return false
            // An explicit in-app typed request is not a biometric match or lease renewal.
            synchronized(instance.voiceTurnGate) {
                instance.beginOwnerTurn(trustedInput = true, inheritLease = false)
                synchronized(instance.currentTurnUserText) { instance.currentTurnUserText.clear() }
            }
            socket.sendClientContent(text)
            JarvisApp.instance.chatRepository.addTurn(text, "")
            return true
        }

        fun cancelActiveTaskFromOverlay() {
            val service = activeInstance
            if (service != null) service.cancelAllActiveTools()
            else com.jarvis.assistant.automation.agent.AgentTaskEngine.requestCancellation()
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var taskProgressOverlay: com.jarvis.assistant.ui.agent.TaskProgressOverlay? = null
    private var taskProgressOverlayJob: Job? = null
    private var overlayPermissionWarningTaskId: String? = null
    private val preferences by lazy { (applicationContext as JarvisApp).preferences }

    // --- Active-conversation components ---
    @Volatile private var audioRecorder: AudioRecorder? = null
    private var liveSetupJob: Job? = null
    private val voiceTurnGate = VoiceTurnGate()
    @Volatile private var loopSuppressed = false
    private val headsetOnset = java.util.ArrayDeque<ByteArray>()
    private var audioPlayer: AudioPlayer? = null
    @Volatile private var liveWebSocket: GeminiLiveWebSocket? = null
    private var inactivityJob: Job? = null
    private val currentTurnAssistantText = StringBuilder()
    private val currentTurnUserText = StringBuilder()
    private fun userTranscriptSnapshot(): String = synchronized(currentTurnUserText) { currentTurnUserText.toString() }
    @Volatile private var lastUserSpeechDetectedTime = 0L
    @Volatile private var lastPlaybackEndTime = 0L
    private val speakerBargeInGate = com.jarvis.assistant.audio.SpeakerBargeInGate()
    @Volatile private var playbackReferenceLevel = 0f
    @Volatile private var modelOutputInProgress = false
    @Volatile private var speakerBargeInPending = false
    @Volatile private var speakerBargeInDeadline = 0L
    @Volatile private var speakerBargeInCapture = false
    private var hasSpeechInCurrentUtterance = false
    private var hasSignalledUtteranceEnd = false
    private var consecutiveVoicedFrames = 0
    private var totalVoicedFramesInCurrentUtterance = 0
    private var ambientNoiseFloor = 0.03f
    private var thinkingTimeoutJob: Job? = null
    private var isPendingBackgroundTransition = false
    @Volatile
    private var suppressAudioUntilTurnComplete = false
    @Volatile
    private var isExecutingTool = false
    private val currentUtteranceAudioStream = java.io.ByteArrayOutputStream()
    private val isCurrentTurnOwnerVoiceVerified: Boolean
        get() = !ownerCheckRequired() || voiceTurnGate.isVerified()
    private val preSpeechRingBuffer = java.util.ArrayDeque<ByteArray>(12)
    private val audioConversationGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var startupAudioBuffer: FreshPcmBuffer? = null
    @Volatile
    private var lastCompletedTaskSummary: String? = null
    @Volatile private var lastVerifiedCompletionAt = 0L
    @Volatile
    private var lastOpenedWebUrl: String? = null
    @Volatile
    private var lastOpenedWebTime: Long = 0L

    // Autonomous Multi-Step Chaining Engine
    @Volatile
    private var isAutonomousTaskRunning = false
    @Volatile
    private var autonomousTaskGoal = ""
    @Volatile
    private var bulkEndOfListVerified = false
    @Volatile
    private var bulkNoProgressScrollCount = 0
    private var lastBulkScreenSignature: com.jarvis.assistant.automation.agent.ScreenSignature? = null
    @Volatile
    private var autonomousStepCount = 0
    @Volatile
    private var autonomousContinuationAttempts = 0
    @Volatile
    private var autonomousWaitingForUser = false
    @Volatile
    private var autoResumeAwaitingResponse = false
    @Volatile
    private var isAutonomousContinuationTurn = false
    private val autonomousAudioLock = Any()
    private val autonomousAudioBuffer = mutableListOf<ByteArray>()
    private var autonomousAudioBufferBytes = 0
    private val autonomousSpokenFingerprints = mutableListOf<String>()
    private var autonomousSpokenUpdateCount = 0
    @Volatile
    private var lastResponseTimedOut = false
    @Volatile
    private var isGoogleFlowCreationTask = false
    @Volatile
    private var flowPromptVerified = false
    @Volatile
    private var flowGenerationVerified = false
    @Volatile
    private var lastVerifiedFlowPrompt = ""
    private var autonomousLoopJob: Job? = null
    private val MAX_AUTONOMOUS_STEPS = 25
    // Mic voice-activity tuning. Raised so room noise no longer flips LISTENING/THINKING when nobody speaks.
    private val VAD_MIN_THRESHOLD = 0.05f
    private val VAD_NOISE_MULTIPLIER = 2.0f
    private val VAD_START_FRAMES = 5
    @Volatile private var languageNeedsPause = false
    private val VAD_MIN_UTTERANCE_FRAMES = 10
    // Loop guard: once tripped, ALL automation tools are refused until the user speaks again.
    @Volatile
    private var autonomousHardStop = false
    @Volatile
    private var consecutiveToolFailures = 0
    private val MAX_CONSECUTIVE_FAILURES = 4
    private var lastToolSignature = ""
    private var sameToolRepeatCount = 0
    private val toolExecutionMutex = Mutex()
    private val activeToolJobs = CopyOnWriteArrayList<Job>()
    private var activeToolJob: Job? = null

    private fun isInstagramBulkTask(): Boolean {
        val goal = autonomousTaskGoal.lowercase(Locale.ROOT)
        return com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(goal).isBulkAction &&
            goal.contains("instagram") &&
            (goal.contains("like") || goal.contains("liked") || goal.contains("reel"))
    }

    private fun automationToolTimeoutMs(): Long {
        val goal = autonomousTaskGoal.ifBlank { userTranscriptSnapshot() }.lowercase(Locale.ROOT)
        val bulk = com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(goal).isBulkAction
        return when {
            bulk && goal.contains("instagram") -> 480_000L
            goal.contains("spotify") && listOf("play", "bajao", "chalao").any(goal::contains) -> 120_000L
            else -> 25_000L
        }
    }

    private fun autonomousTaskStepLimit(): Int = if (isInstagramBulkTask()) 400 else MAX_AUTONOMOUS_STEPS

    private fun expectedPackageForTask(goal: String): String? {
        val text = goal.lowercase(Locale.ROOT)
        return when {
            "instagram" in text -> "instagram"
            "spotify" in text -> "spotify"
            "youtube" in text -> "youtube"
            "amazon" in text -> "amazon"
            "gmail" in text || "email" in text -> "com.google.android.gm"
            "whatsapp" in text -> "whatsapp"
            "where is my train" in text || ("train" in text && ("station" in text || "route" in text || "secunderabad" in text || "kagaznagar" in text)) -> "whereismytrain"
            "google photos" in text || "photos app" in text -> "photos"
            "chrome" in text || "browser" in text || "github" in text || "repository" in text || "google search" in text -> "chrome"
            else -> null
        }
    }

    private fun isExplicitContinuationUtterance(text: String): Boolean {
        val clean = text.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]+"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (clean in setOf("yes", "yeah", "yep", "haan", "han", "ok", "okay", "theek hai", "continue", "resume", "go on")) {
            return true
        }
        val hasContinuation = listOf("continue", "resume", "go on", "keep going", "aage badho", "aage karo")
            .any { containsPhrase(clean, it) }
        val startsNewTask = listOf("open", "search", "send", "play", "unlike", "delete", "call", "message", "type")
            .any { containsPhrase(clean, it) }
        return hasContinuation && !startsNewTask
    }

    /** Do not block an authorized task merely because the model phrased an update as a question. */
    private fun assistantNeedsUserDecision(response: String): Boolean {
        val text = response.lowercase(Locale.ROOT)
        return listOf(
            "need your permission", "need permission", "please confirm", "please provide",
            "which account", "which one", "what should i", "enter the code",
            "enter otp", "verification code", "approve this"
        ).any(text::contains)
    }

    /** Keeps automatic task narration useful and prevents duplicate spoken blockers/statuses. */
    private fun rememberAutonomousSpokenUpdate(text: String) {
        val fingerprint = autonomousSpeechFingerprint(text)
        if (fingerprint.isBlank()) return
        synchronized(autonomousSpokenFingerprints) {
            if (autonomousSpokenFingerprints.none { areSimilarAutonomousUpdates(it, fingerprint) }) {
                autonomousSpokenFingerprints += fingerprint
                if (autonomousSpokenFingerprints.size > 8) autonomousSpokenFingerprints.removeAt(0)
                autonomousSpokenUpdateCount++
            }
        }
    }

    private fun shouldSpeakAutonomousUpdate(text: String, isFinalResult: Boolean): Boolean {
        val candidate = text.ifBlank { lastCompletedTaskSummary.orEmpty() }.trim()
        if (candidate.isBlank()) return false
        val fingerprint = autonomousSpeechFingerprint(candidate)
        if (fingerprint.isBlank()) return false
        val needsDecision = assistantNeedsUserDecision(candidate)
        synchronized(autonomousSpokenFingerprints) {
            val repeated = autonomousSpokenFingerprints.any { areSimilarAutonomousUpdates(it, fingerprint) }
            if (repeated) return false
            if (autonomousSpokenUpdateCount >= 3 && !isFinalResult && !needsDecision) return false
            if (!repeated) {
                autonomousSpokenFingerprints += fingerprint
                if (autonomousSpokenFingerprints.size > 8) autonomousSpokenFingerprints.removeAt(0)
                autonomousSpokenUpdateCount++
            }
        }
        return true
    }

    private fun autonomousSpeechFingerprint(text: String): String {
        val clean = text.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{N} ]+"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (clean.isBlank()) return ""
        if (clean.contains("screen") && (clean.contains("share") || clean.contains("sharing"))) return "screen share status"
        if (clean.contains("accessibility") || clean.contains("permission")) return "permission status"
        if (clean.contains("not visible") || clean.contains("can't see") || clean.contains("cannot see") || clean.contains("nothing is showing")) return "screen visibility status"
        val ignored = setOf("the", "a", "an", "i", "am", "is", "are", "it", "to", "and", "now", "just", "please", "your", "this", "that", "on", "in", "for", "with")
        return clean.split(' ').filter { it.length > 2 && it !in ignored }.distinct().sorted().joinToString(" ")
    }

    private fun areSimilarAutonomousUpdates(first: String, second: String): Boolean {
        if (first == second) return true
        val a = first.split(' ').filter(String::isNotBlank).toSet()
        val b = second.split(' ').filter(String::isNotBlank).toSet()
        if (a.isEmpty() || b.isEmpty()) return false
        val overlap = a.intersect(b).size.toFloat() / a.union(b).size.toFloat()
        return overlap >= 0.62f
    }

    private fun setConversationState(state: ConversationState) {
        if (_conversationState.value != state) {
            _conversationState.value = state
            updateNotification()
        }
    }

    /**
     * Immediately aborts all running and pending tool executions, resetting the automation loop.
     */
    fun cancelAllActiveTools() {
        Log.i("JarvisService", "cancelAllActiveTools: Aborting all active and pending tool calls (${activeToolJobs.size} jobs)")
        com.jarvis.assistant.automation.agent.AgentTaskEngine.requestCancellation()
        isAutonomousContinuationTurn = false
        synchronized(autonomousAudioLock) {
            autonomousAudioBuffer.clear()
            autonomousAudioBufferBytes = 0
        }
        isAutonomousTaskRunning = false
        autonomousStepCount = 0
        isGoogleFlowCreationTask = false
        flowPromptVerified = false
        flowGenerationVerified = false
        lastVerifiedFlowPrompt = ""
        autonomousLoopJob?.cancel()
        autonomousLoopJob = null
        for (job in activeToolJobs) {
            job.cancel()
        }
        activeToolJobs.clear()
        activeToolJob = null
        isExecutingTool = false
        com.jarvis.assistant.automation.agent.SerializedActionExecutor.cancelAllPendingActions()
    }

    // Pending tool call queue: tool calls are queued when owner voice verification hasn't completed yet
    private data class PendingToolCall(
        val callId: String, val name: String, val args: JSONObject,
        val turnId: Long, val socket: GeminiLiveWebSocket, val transcript: String
    )
    private val pendingToolCalls = java.util.concurrent.ConcurrentLinkedQueue<PendingToolCall>()

    private fun ownerCheckRequired() = preferences.isOwnerVoiceEnabled && preferences.hasOwnerVoiceProfile()

    private fun beginOwnerTurn(trustedInput: Boolean = false, inheritLease: Boolean = true): Long {
        val turn = voiceTurnGate.begin(trustedInput, inheritLease && ownerCheckRequired(), SystemClock.elapsedRealtime())
        pendingToolCalls.removeIf { !voiceTurnGate.isCurrent(it.turnId) }
        return turn
    }

    private fun resetVoiceTurnForTransport() = synchronized(voiceTurnGate) {
        beginOwnerTurn()
        synchronized(currentTurnAssistantText) { currentTurnAssistantText.clear() }
        synchronized(currentTurnUserText) { currentTurnUserText.clear() }
        _liveAssistantResponse.value = ""
        _liveUserTranscript.value = ""
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false
        consecutiveVoicedFrames = 0
        totalVoicedFramesInCurrentUtterance = 0
        synchronized(currentUtteranceAudioStream) { currentUtteranceAudioStream.reset() }
        synchronized(preSpeechRingBuffer) { preSpeechRingBuffer.clear() }
    }

    /** Real-time video and audio are concurrent input modalities in Gemini Live. */
    fun canSendVideoFrame(): Boolean {
        val ws = liveWebSocket ?: return false
        return com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value && ws.isSessionReady()
    }

    // --- Standby / wake-word components ---
    @Volatile private var wakeReader: Job? = null
    @Volatile private var useSpeechFallback = false
    private var voskSpeechService: SpeechService? = null
    private var tts: TextToSpeech? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private var standbyActivatedTime = 0L
    @Volatile
    private var isPendingWakeGreeting = false
    private var headsetAudioRouter: com.jarvis.assistant.audio.HeadsetAudioRouter? = null

    private val displayAwake = java.util.concurrent.atomic.AtomicBoolean(true)
    private val screenGate = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val off = intent?.action == Intent.ACTION_SCREEN_OFF
            val unlocked = !off && com.jarvis.assistant.automation.UiAvailability.ready(this@JarvisConversationService)
            displayAwake.set(unlocked)
            if (!unlocked) com.jarvis.assistant.automation.features.TaskTools.suspendForScreen(applicationContext)
            else com.jarvis.assistant.automation.features.TaskTools.resumeFromScreen(applicationContext)
        }
    }
    private val defaultNetwork = object : android.net.ConnectivityManager.NetworkCallback() {
        private var validated:android.net.Network?=null
        override fun onLost(network:android.net.Network){
            if(validated==network) validated=null
        }
        override fun onCapabilitiesChanged(network:android.net.Network,caps:android.net.NetworkCapabilities){
            if(!caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)){
                if(validated==network) validated=null
                return
            }
            if(validated==network) return
            validated=network
            if(activeInstance===this@JarvisConversationService && _isSessionOn.value && !_isStandby.value)
                liveWebSocket?.retryTransport()
        }
    }

    override fun onCreate() {
        super.onCreate()
        displayAwake.set(com.jarvis.assistant.automation.UiAvailability.ready(this))
        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(screenGate, screenFilter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenGate, screenFilter)
        }
        runCatching { getSystemService(android.net.ConnectivityManager::class.java).registerDefaultNetworkCallback(defaultNetwork) }
        activeInstance = this
        createChannel()
        initTts()
        headsetAudioRouter = com.jarvis.assistant.audio.HeadsetAudioRouter(applicationContext)
        taskProgressOverlay = com.jarvis.assistant.ui.agent.TaskProgressOverlay(this)
        taskProgressOverlayJob = serviceScope.launch(Dispatchers.Main.immediate) {
            combine(
                com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState,
                JarvisApp.isAppForeground,
                _isSessionOn,
                _isStandby
            ) { snapshot, appForeground, sessionOn, standbyOn ->
                snapshot to (JarvisApp.instance.preferences.taskOverlayMode == "always" || (!appForeground && (sessionOn || standbyOn)))
            }.collect { (snapshot, showIdleAvatar) ->
                val shown = taskProgressOverlay?.update(snapshot, showIdleAvatar) == true
                if (snapshot != null && !shown && overlayPermissionWarningTaskId != snapshot.taskId) {
                    overlayPermissionWarningTaskId = snapshot.taskId
                    _events.emit("Task progress is shown inside ULTRON Home. Allow Display over other apps if you want the floating task panel over Instagram, Spotify, and Chrome.")
                }
            }
        }
        serviceScope.launch(Dispatchers.Main.immediate) {
            var previousAvailability: List<Any>? = null
            while (isActive) {
                delay(900L)
                if (_isSessionOn.value &&
                    (!PermissionHelper.hasRecordAudioPermission(this@JarvisConversationService) ||
                        !PermissionHelper.hasNotificationPermission(this@JarvisConversationService))) {
                    Log.w("JarvisService", "A required runtime permission was revoked during the live session; stopping the session")
                    stopActiveConversation()
                    serviceScope.launch { _events.emit("ULTRON paused because a required permission was turned off. Re-enable it in System Permissions to continue.") }
                }
                if (com.jarvis.assistant.automation.agent.AgentTaskEngine.current() != null &&
                    !PermissionHelper.isAccessibilityServiceEnabled(this@JarvisConversationService)) {
                    Log.w("JarvisService", "Accessibility was disabled during an active task; clearing task progress")
                    isAutonomousTaskRunning = false
                    com.jarvis.assistant.automation.agent.AgentTaskEngine.resetForSession()
                }
                val snapshot = com.jarvis.assistant.automation.agent.AgentTaskEngine.taskState.value
                val prefs = (application as JarvisApp).preferences
                val appForeground = JarvisApp.isAppForeground.value
                val showIdleAvatar = prefs.taskOverlayMode == "always" || (!appForeground && (_isSessionOn.value || _isStandby.value))
                val availability = listOf(
                    prefs.isTaskOverlayEnabled,
                    PermissionHelper.hasOverlayPermission(this@JarvisConversationService),
                    prefs.taskOverlayAvatar,
                    prefs.taskOverlayMode,
                    prefs.taskOverlayEdge,
                    appForeground,
                    _isSessionOn.value,
                    _isStandby.value
                )
                if (availability != previousAvailability) {
                    previousAvailability = availability
                    taskProgressOverlay?.update(snapshot, showIdleAvatar)
                }
            }
        }
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale.US
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            Log.d("JarvisService", "TTS onStart: $utteranceId")
                        }

                        override fun onDone(utteranceId: String?) {
                            Log.d("JarvisService", "TTS onDone: $utteranceId")
                            handleTtsDone(utteranceId)
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            Log.e("JarvisService", "TTS onError: $utteranceId")
                            handleTtsDone(utteranceId)
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            Log.e("JarvisService", "TTS onError: $utteranceId code: $errorCode")
                            handleTtsDone(utteranceId)
                        }
                    })
                }
            }
        } catch (e: Exception) {
            Log.e("JarvisService", "Failed to init TTS: ${e.message}")
        }
    }

    private fun handleTtsDone(utteranceId: String?) {
        // Robotic system announcements disabled; all speech is handled via natural Gemini Live neural audio.
    }

    private fun ensureMicrophoneForegroundService() {
        val notification = buildNotification()
        var combinedTypes = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
            com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value) {
            combinedTypes = combinedTypes or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            try {
                startForeground(NOTIFICATION_ID, notification, combinedTypes)
                Log.d("JarvisService", "startForeground elevated to types=$combinedTypes")
            } catch (e: Exception) {
                Log.w("JarvisService", "startForeground with combined types failed: ${e.message}")
                try {
                    startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                } catch (_: Exception) {
                    try {
                        startForeground(NOTIFICATION_ID, notification)
                    } catch (_: Exception) {}
                }
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    fun elevateToMediaProjection(): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val notification = buildNotification()
            val types = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            try {
                startForeground(NOTIFICATION_ID, notification, types)
                Log.i("JarvisService", "Foreground service elevated to include MEDIA_PROJECTION")
                return true
            } catch (e: Exception) {
                Log.w("JarvisService", "Failed to elevate to MEDIA_PROJECTION: ${e.message}")
                return false
            }
        }
        return true
    }

    fun demoteFromMediaProjection() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val notification = buildNotification()
            val types = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            try {
                startForeground(NOTIFICATION_ID, notification, types)
                Log.i("JarvisService", "Foreground service demoted from MEDIA_PROJECTION")
            } catch (e: Exception) {
                Log.w("JarvisService", "Failed to demote from MEDIA_PROJECTION: ${e.message}")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureMicrophoneForegroundService()
        acquireWakeLock()

        when (intent?.action) {
            ACTION_START_CONVERSATION -> {
                com.jarvis.assistant.audio.JarvisSoundEffects.playWakeSound()
                beginActiveConversation()
            }
            ACTION_ENTER_STANDBY -> enterStandby(announce = false)
            ACTION_STOP_ALL -> {
                fullStop()
                return START_NOT_STICKY
            }
            else -> {
                // System restarted service or restarted after recents removal
                if (!_isSessionOn.value && !_isStandby.value) {
                    enterStandby(announce = false)
                }
            }
        }
        return START_STICKY
    }

    // ---------------------------------------------------------------------
    // Active conversation
    // ---------------------------------------------------------------------

    private suspend fun generateCurrentSystemPrompt(): String {
        val app = application as? JarvisApp ?: return ""
        return withContext(Dispatchers.IO) {
            val memoryContext = app.memoryManager.getSystemPromptContext()
            val pendingPlan = com.jarvis.assistant.automation.features.TaskTools.pendingLine(app)
            val favSong = preferences.favoriteSong
            com.jarvis.assistant.util.PromptGenerator.generateSystemPrompt(
                personality = preferences.personality,
                userName = preferences.userName,
                memoryContext = memoryContext + pendingPlan + Evolution.voice(app) +
                    "\nWhen asked to check ULTRON for errors and report them, summarize the recorded Evolution observations only. Never start a code change for a read-only question.",
                favoriteSong = favSong,
                userBirthday = preferences.userBirthday,
                userLocation = preferences.userLocation,
                isTorchOn = app.phoneControlManager.isTorchOn,
                language = preferences.language,
                isSilentExecutionMode = preferences.isSilentExecutionMode
            )
        }
    }

    // A network pause or a flush must not clear the user transcript before the server finishes.
    private fun finishAfterPlayback() {
        if (modelOutputInProgress || speakerBargeInPending || speakerBargeInCapture ||
            audioPlayer?.isPlaying() == true) return
        synchronized(voiceTurnGate) {
            if (modelOutputInProgress || speakerBargeInPending || speakerBargeInCapture ||
                !voiceTurnGate.claimFinalization()) return
            finalizeTurn()
            if (_isSessionOn.value) setConversationState(ConversationState.IDLE)
        }
    }

    private fun beginInterruption() {
        thinkingTimeoutJob?.cancel()
        beginOwnerTurn()
        speakerBargeInDeadline = SystemClock.elapsedRealtime() + 4000L
        speakerBargeInPending = modelOutputInProgress
        speakerBargeInCapture = true
        loopSuppressed = false
        suppressAudioUntilTurnComplete = false
        audioPlayer?.flush()
        runCatching { tts?.stop() }
        synchronized(currentTurnUserText) { currentTurnUserText.clear() }
        currentTurnAssistantText.clear()
        _liveUserTranscript.value = ""
        _liveAssistantResponse.value = ""
        hasExecutedCommandInCurrentTurn = false
        lastHandledCommandText = ""
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false
        consecutiveVoicedFrames = 0
        totalVoicedFramesInCurrentUtterance = 0
        synchronized(preSpeechRingBuffer) { preSpeechRingBuffer.clear() }
        synchronized(currentUtteranceAudioStream) { currentUtteranceAudioStream.reset() }
        startupAudioBuffer?.close()
        liveWebSocket?.discardPendingAudio()
        setConversationState(ConversationState.LISTENING)
    }

    private fun waitingForInterruptedTurn(): Boolean {
        if (!speakerBargeInPending) return false
        if (SystemClock.elapsedRealtime() < speakerBargeInDeadline) return true
        speakerBargeInPending = false
        return false
    }

    private fun canRefreshPlugins(): Boolean =
        _conversationState.value == ConversationState.IDLE && !isExecutingTool && !isAutonomousTaskRunning &&
            !hasSpeechInCurrentUtterance && !modelOutputInProgress && audioPlayer?.isPlaying() != true &&
            tts?.isSpeaking != true && !speakerBargeInPending && !speakerBargeInCapture

    private fun beginActiveConversation(wakeTriggered: Boolean = false) {
        languageNeedsPause = com.jarvis.assistant.pro.TeluguCommands.preferred(preferences.language, java.util.Locale.getDefault().language)
        if (_isSessionOn.value) return
        com.jarvis.assistant.automation.agent.AgentTaskEngine.resetForSession()
        isAutonomousContinuationTurn = false
        synchronized(autonomousAudioLock) {
            autonomousAudioBuffer.clear()
            autonomousAudioBufferBytes = 0
        }
        synchronized(autonomousSpokenFingerprints) {
            autonomousSpokenFingerprints.clear()
            autonomousSpokenUpdateCount = 0
        }
        exitStandbyListening()
        isPendingWakeGreeting = wakeTriggered

        val app = application as JarvisApp
        val preferences = app.preferences
        val apiKey = preferences.apiKey.trim()
        if (apiKey.isBlank()) {
            _liveError.value = JarvisLiveError(
                title = "API KEY MISSING",
                message = "No Gemini API Key configured. Please enter your API Key in Settings to activate ULTRON.",
                errorCode = "API_KEY_MISSING",
                actionText = "OPEN SETTINGS"
            )
            serviceScope.launch { _events.emit("Please configure your Gemini API Key in Settings first.") }
            fullStop()
            return
        }

        if (!PermissionHelper.hasConversationPermissions(this)) {
            _liveError.value = JarvisLiveError(
                title = "PERMISSIONS REQUIRED",
                message = "ULTRON requires Microphone and Notification permissions to run. Please grant them in Authorizations.",
                errorCode = "PERMISSIONS_MISSING",
                actionText = "GRANT PERMISSIONS"
            )
            serviceScope.launch { _events.emit("Please allow all required permissions in Settings to use ULTRON.") }
            fullStop()
            return
        }

        _liveError.value = null

        val conversationGeneration = audioConversationGeneration.incrementAndGet()
        fun isCurrentAudioSession() = _isSessionOn.value &&
            audioConversationGeneration.get() == conversationGeneration
        val startupToken = Any()
        val startupBuffer = FreshPcmBuffer().apply { open(startupToken) }
        startupAudioBuffer?.close()
        startupAudioBuffer = startupBuffer
        speakerBargeInGate.reset()
        headsetOnset.clear()
        suppressAudioUntilTurnComplete = false
        loopSuppressed = false
        voiceTurnGate.cancelFinalization()
        playbackReferenceLevel = 0f
        modelOutputInProgress = false
        speakerBargeInPending = false
        speakerBargeInCapture = false
        _isSessionOn.value = true
        _isStandby.value = false
        lastResponseTimedOut = false
        val now = System.currentTimeMillis()
        lastUserSpeechDetectedTime = now
        synchronized(voiceTurnGate) {
            if (!wakeTriggered) voiceTurnGate.clearLease()
            beginOwnerTurn()
        }
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false
        currentTurnAssistantText.clear()
        synchronized(currentTurnUserText) { currentTurnUserText.clear() }
        startInactivityTimer()
        setConversationState(ConversationState.IDLE)
        updateNotification()
        headsetAudioRouter?.start()

        audioPlayer = AudioPlayer(
            onPlaybackStateChanged = { isPlaying ->
                if (isCurrentAudioSession()) {
                    if (isPlaying) {
                        com.jarvis.assistant.ultron.UltronHealth.playback()
                        setConversationState(ConversationState.SPEAKING)
                    } else {
                        lastPlaybackEndTime = android.os.SystemClock.elapsedRealtime()
                        finishAfterPlayback()
                    }
                }
            },
            onPlaybackAmplitude = { amp ->
                if (isCurrentAudioSession()) playbackReferenceLevel = amp
                if (isCurrentAudioSession() && _conversationState.value == ConversationState.SPEAKING) {
                    _audioLevel.value = amp
                    _audioFrequency.value = com.jarvis.assistant.audio.AudioFrequencyData(
                        amplitude = amp,
                        pitchHz = 180f,
                        bass = (amp * 0.7f).coerceIn(0f, 1f),
                        mid = (amp * 0.9f).coerceIn(0f, 1f),
                        high = (amp * 0.4f).coerceIn(0f, 1f)
                    )
                }
            }
        ).apply { start() }

        liveSetupJob = serviceScope.launch(Dispatchers.IO) {
            val initialRevision = JvaPlugins.revision.value
            val systemPrompt = generateCurrentSystemPrompt()

            withContext(Dispatchers.Main) {
                if (!isCurrentAudioSession()) return@withContext
                liveWebSocket = GeminiLiveWebSocket(
                    apiKey = apiKey,
                    model = preferences.aiModel,
                    voiceName = preferences.voice,
                    systemPrompt = systemPrompt,
                    spokenLanguage = preferences.language,
                    listener = object : GeminiLiveWebSocket.Listener {
                        private var hasConnectionAttempt = false
                        private var openingCueSent = false
                        override fun onConnectionStateChanged(status: String) {
                            if (!isCurrentAudioSession()) return
                            _connectionStatus.value = status
                            updateNotification()
                            if (status == "CONNECTING...") {
                                // Keep the first startup utterance; a replacement attempt cannot
                                // inherit uncompleted verification work.
                                if (hasConnectionAttempt) resetVoiceTurnForTransport()
                                hasConnectionAttempt = true
                            }
                            if (status == "LIVE") {
                                _liveError.value = null
                                // The capture thread drains only fresh PCM for this socket attempt.
                                // Reset autonomous task state on fresh connection
                                isAutonomousTaskRunning = false
                                isAutonomousContinuationTurn = false
                                synchronized(autonomousAudioLock) {
                                    autonomousAudioBuffer.clear()
                                    autonomousAudioBufferBytes = 0
                                }
                                autonomousStepCount = 0
                                autonomousLoopJob?.cancel()
                                autonomousLoopJob = null
                                if (_conversationState.value != ConversationState.SPEAKING && _conversationState.value != ConversationState.THINKING) {
                                    setConversationState(ConversationState.IDLE)
                                }
                                if (!openingCueSent) {
                                    openingCueSent = true
                                    if (!hasSpeechInCurrentUtterance) {
                                        val kind = if (isPendingWakeGreeting) {
                                            com.jarvis.assistant.ultron.UltronBrain.Kind.WAKE
                                        } else {
                                            com.jarvis.assistant.ultron.UltronBrain.Kind.POWER_ON
                                        }
                                        isPendingWakeGreeting = false
                                        val cue = com.jarvis.assistant.ultron.UltronBrain.cue(kind, false)
                                        if (!cue.isNullOrBlank()) liveWebSocket?.sendClientContent(cue)
                                    } else {
                                        isPendingWakeGreeting = false
                                    }
                                }
                            }
                        }

                        private var audioChunksReceivedInTurn = 0

                        override fun onTransportRetired() {
                            if (!isCurrentAudioSession()) return
                            // Invalidate verification work, incomplete transcripts and retired PCM.
                            // A genuinely matched, unexpired lease keeps its existing fixed lifetime.
                            resetVoiceTurnForTransport()
                            modelOutputInProgress = false
                            speakerBargeInPending = false
                            speakerBargeInCapture = false
                            loopSuppressed = false
                            suppressAudioUntilTurnComplete = false
                            thinkingTimeoutJob?.cancel()
                            thinkingTimeoutJob = null
                            audioChunksReceivedInTurn = 0
                            synchronized(autonomousAudioLock) {
                                autonomousAudioBuffer.clear()
                                autonomousAudioBufferBytes = 0
                            }
                            audioPlayer?.flush()
                            if (_conversationState.value == ConversationState.SPEAKING ||
                                _conversationState.value == ConversationState.THINKING) {
                                setConversationState(ConversationState.IDLE)
                            }
                        }

                        override fun onAudioDataReceived(pcmData: ByteArray) {
                            if (!isCurrentAudioSession()) return
                            if (waitingForInterruptedTurn() || loopSuppressed) return
                            speakerBargeInCapture = false
                            if (!modelOutputInProgress) audioPlayer?.notifyTurnStarted()
                            modelOutputInProgress = true
                            thinkingTimeoutJob?.cancel()
                            thinkingTimeoutJob = null
                            lastResponseTimedOut = false
                            if (suppressAudioUntilTurnComplete) {
                                Log.w("JarvisService", "onAudioDataReceived: Audio suppressed (suppressAudioUntilTurnComplete=true)")
                                return
                            }
                            // Silent execution applies to task narration, while leaving ordinary
                            // conversation audible. Read the preference dynamically so toggling
                            // it during a session takes effect immediately.
                            if (preferences.isSilentExecutionMode &&
                                (isAutonomousTaskRunning || hasExecutedCommandInCurrentTurn || !lastCompletedTaskSummary.isNullOrBlank())
                            ) {
                                audioPlayer?.flush()
                                return
                            }
                            if (isAutonomousContinuationTurn) {
                                synchronized(autonomousAudioLock) {
                                    if (autonomousAudioBufferBytes + pcmData.size <= 2_000_000) {
                                        autonomousAudioBuffer += pcmData.copyOf()
                                        autonomousAudioBufferBytes += pcmData.size
                                    }
                                }
                                return
                            }
                            audioChunksReceivedInTurn++
                            if (audioChunksReceivedInTurn % 25 == 1) {
                                Log.d("JarvisService", "Streaming audio chunk #$audioChunksReceivedInTurn (${pcmData.size} bytes) to AudioPlayer")
                            }
                            setConversationState(ConversationState.SPEAKING)
                            audioPlayer?.enqueueAudio(pcmData)
                        }

                        override fun onAssistantTextReceived(textChunk: String) {
                            if (!isCurrentAudioSession()) return
                            if (textChunk.isBlank() || waitingForInterruptedTurn() || loopSuppressed) return
                            speakerBargeInCapture = false
                            if (!modelOutputInProgress) audioPlayer?.notifyTurnStarted()
                            modelOutputInProgress = true
                            thinkingTimeoutJob?.cancel()
                            thinkingTimeoutJob = null
                            lastResponseTimedOut = false
                            val repeated = synchronized(currentTurnAssistantText) {
                                LiveStreamGuard.append(currentTurnAssistantText, textChunk, keepRepeatedPhrases = true)
                                val cut = LiveStreamGuard.repeatedTailStart(currentTurnAssistantText.toString())
                                if (cut != null) currentTurnAssistantText.setLength(cut)
                                _liveAssistantResponse.value = com.jarvis.assistant.ultron.UltronPersonality.spoken(currentTurnAssistantText.toString())
                                cut != null
                            }
                            if (repeated) {
                                loopSuppressed = true
                                audioPlayer?.flush()
                                setConversationState(ConversationState.IDLE)
                                Log.w("JarvisService", "Suppressed repeated speech for this answer")
                            }
                        }

                        override fun onUserTextReceived(textChunk: String) {
                            if (!isCurrentAudioSession()) return
                            lastUserSpeechDetectedTime = System.currentTimeMillis()
                            val trimmed = textChunk.trim()
                            var transcriptTurn = voiceTurnGate.current()
                            if (trimmed.isNotEmpty()) {
                                val startsNewUserTurn = userTranscriptSnapshot().isEmpty()
                                transcriptTurn = if (startsNewUserTurn && !hasSpeechInCurrentUtterance)
                                    beginOwnerTurn() else voiceTurnGate.current()
                                val answeringTaskBlocker = startsNewUserTurn && isAutonomousTaskRunning && autonomousWaitingForUser
                                if (answeringTaskBlocker) {
                                    autonomousWaitingForUser = false
                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.resumeAfterUserInput()
                                }
                                if (startsNewUserTurn && isAutonomousTaskRunning && !isExplicitContinuationUtterance(trimmed) && !answeringTaskBlocker) {
                                    Log.i("JarvisService", "New user request superseded the previous automation task; cancelling stale actions.")
                                    cancelAllActiveTools()
                                    autonomousTaskGoal = ""
                                    autonomousContinuationAttempts = 0
                                    bulkEndOfListVerified = false
                                    bulkNoProgressScrollCount = 0
                                    lastBulkScreenSignature = null
                                    autoResumeAwaitingResponse = false
                                }
                                if (startsNewUserTurn && autonomousHardStop) {
                                    val resumeExistingTask = isExplicitContinuationUtterance(trimmed) && autonomousTaskGoal.isNotBlank() &&
                                        com.jarvis.assistant.automation.agent.AgentTaskEngine.current() != null
                                    Log.i("JarvisService", if (resumeExistingTask) "User requested continuation; preserving the original task and resuming from fresh UI." else "New user request received: clearing automation hard stop.")
                                    autonomousHardStop = false
                                    autonomousContinuationAttempts = 0
                                    consecutiveToolFailures = 0
                                    sameToolRepeatCount = 0
                                    lastToolSignature = ""
                                    if (resumeExistingTask) {
                                        isAutonomousTaskRunning = true
                                        autonomousStepCount = 0
                                        com.jarvis.assistant.automation.agent.AgentTaskEngine.resumeAfterUserInput()
                                    } else {
                                        isAutonomousTaskRunning = false
                                        autonomousStepCount = 0
                                        autonomousTaskGoal = ""
                                    }
                                }
                                synchronized(voiceTurnGate) {
                                    if (!voiceTurnGate.isCurrent(transcriptTurn)) return
                                    synchronized(currentTurnUserText) {
                                        LiveStreamGuard.append(currentTurnUserText, trimmed)
                                        _liveUserTranscript.value = userTranscriptSnapshot().trim()
                                    }
                                }
                                if (_conversationState.value == ConversationState.IDLE) {
                                    setConversationState(ConversationState.LISTENING)
                                }
                            }
                            lastResponseTimedOut = false
                            updateNotification()
                            val userText = userTranscriptSnapshot().lowercase(Locale.ROOT)
                            if (!voiceTurnGate.isCurrent(transcriptTurn)) return
                            if (isExplicitShutdownCommand(userText) && voiceTurnGate.authorized(transcriptTurn, ownerCheckRequired())) {
                                Log.i("JarvisService", "Detected shutdown command in user speech")
                                shutdownCompletely()
                                return
                            }
                            if (isStopCommand(userText)) {
                                Log.i("JarvisService", "Detected explicit stop/cancel in user speech. Aborting all tasks.")
                                cancelAllActiveTools()
                                com.jarvis.assistant.automation.features.TaskTools.cancelSaved(this@JarvisConversationService)
                                // Part 16: "stop" also cuts the spoken answer right now
                                suppressAudioUntilTurnComplete = true
                                audioPlayer?.flush()
                            }
                            if (isExplicitStandbyCommand(userText) && voiceTurnGate.authorized(transcriptTurn, ownerCheckRequired())) {
                                Log.i("JarvisService", "Detected explicit background / standby command in user speech")
                                minimizeToHomeScreen()
                                enterStandby(announce = true)
                                return
                            }
                            // Wait for the completed user utterance before applying a local fallback.
                        }

                        override fun onInterrupted() {
                            if (!isCurrentAudioSession()) return
                            modelOutputInProgress = false
                            voiceTurnGate.cancelFinalization()
                            loopSuppressed = false
                            if (speakerBargeInPending || speakerBargeInCapture) {
                                // This acknowledges the old answer; preserve the new utterance/onset.
                                speakerBargeInPending = false
                                suppressAudioUntilTurnComplete = false
                                return
                            }
                            val hasHeadset = headsetAudioRouter?.isHeadsetConnected() == true
                            Log.w("JarvisService", "onInterrupted received from server (hasHeadset=$hasHeadset, state=${_conversationState.value})")
                            val userTurnInProgress = hasSpeechInCurrentUtterance || userTranscriptSnapshot().isNotBlank()
                            val isOwnAutoResumeInterrupt = autoResumeAwaitingResponse &&
                                !userTurnInProgress
                            if (isOwnAutoResumeInterrupt) {
                                Log.i("JarvisService", "Preserving task state for the assistant's automatic continuation")
                                autoResumeAwaitingResponse = false
                            } else {
                                isAutonomousContinuationTurn = false
                                synchronized(autonomousAudioLock) {
                                    autonomousAudioBuffer.clear()
                                    autonomousAudioBufferBytes = 0
                                }
                                cancelAllActiveTools()
                                if (userTurnInProgress && !isExplicitContinuationUtterance(userTranscriptSnapshot())) {
                                    autonomousTaskGoal = ""
                                    autonomousContinuationAttempts = 0
                                    autoResumeAwaitingResponse = false
                                }
                            }
                            thinkingTimeoutJob?.cancel()
                            thinkingTimeoutJob = null
                            suppressAudioUntilTurnComplete = false
                            audioPlayer?.flush()
                            currentTurnAssistantText.clear()
                            _liveAssistantResponse.value = ""
                            if (!userTurnInProgress) {
                                hasExecutedCommandInCurrentTurn = false
                                synchronized(currentTurnUserText) { currentTurnUserText.clear() }
                                _liveUserTranscript.value = ""
                                hasSpeechInCurrentUtterance = false
                                hasSignalledUtteranceEnd = false
                                consecutiveVoicedFrames = 0
                                totalVoicedFramesInCurrentUtterance = 0
                                synchronized(currentUtteranceAudioStream) { currentUtteranceAudioStream.reset() }
                                beginOwnerTurn()
                            }
                            setConversationState(if (userTurnInProgress) ConversationState.LISTENING else ConversationState.IDLE)
                            updateNotification()
                        }

                        override fun onTurnCompleted() {
                            if (!isCurrentAudioSession()) return
                            loopSuppressed = false
                            modelOutputInProgress = false
                            if (speakerBargeInPending) {
                                speakerBargeInPending = false
                                suppressAudioUntilTurnComplete = false
                                audioChunksReceivedInTurn = 0
                                return
                            }
                            val completedTurn = voiceTurnGate.current()
                            if (!voiceTurnGate.seal(completedTurn)) return
                            speakerBargeInCapture = false
                            autoResumeAwaitingResponse = false
                            thinkingTimeoutJob?.cancel()
                            thinkingTimeoutJob = null
                            val assistantTurnText = synchronized(currentTurnAssistantText) { currentTurnAssistantText.toString().trim() }
                            if (isAutonomousContinuationTurn) {
                                isAutonomousContinuationTurn = false
                                val bufferedAudio = synchronized(autonomousAudioLock) {
                                    autonomousAudioBuffer.toList().also {
                                        autonomousAudioBuffer.clear()
                                        autonomousAudioBufferBytes = 0
                                    }
                                }
                                val finalResult = !isAutonomousTaskRunning || !lastCompletedTaskSummary.isNullOrBlank()
                                val speakUpdate = shouldSpeakAutonomousUpdate(assistantTurnText, finalResult)
                                if (speakUpdate && bufferedAudio.isNotEmpty()) {
                                    bufferedAudio.forEach { audioPlayer?.enqueueAudio(it) }
                                    Log.i("JarvisService", "Playing a new autonomous milestone; buffered repeated narration is discarded")
                                } else {
                                    Log.i("JarvisService", "Suppressing repeated or routine speech from automatic task continuation")
                                }
                            } else if (isAutonomousTaskRunning && assistantTurnText.isNotBlank()) {
                                rememberAutonomousSpokenUpdate(assistantTurnText)
                            }
                            audioPlayer?.notifyTurnComplete()
                            val hadSpeech = synchronized(voiceTurnGate) {
                                if (!voiceTurnGate.isCurrent(completedTurn)) return
                                val had = hasSpeechInCurrentUtterance
                                audioChunksReceivedInTurn = 0
                                suppressAudioUntilTurnComplete = false
                                hasSpeechInCurrentUtterance = false
                                hasSignalledUtteranceEnd = false
                                consecutiveVoicedFrames = 0
                                totalVoicedFramesInCurrentUtterance = 0
                                had
                            }
                            if (_conversationState.value == ConversationState.THINKING && (audioPlayer == null || !audioPlayer!!.isPlaying())) {
                                setConversationState(ConversationState.IDLE)
                            }
                            lastResponseTimedOut = false
                            updateNotification()

                            // Owner voice gating: if owner-only mode is active and speaker was not verified, ignore turn completely
                            val hasActualSpeechInThisTurn = userTranscriptSnapshot().isNotEmpty() || hadSpeech
                            if (!voiceTurnGate.isCurrent(completedTurn)) return

                            if (!voiceTurnGate.authorized(completedTurn, ownerCheckRequired()) && hasActualSpeechInThisTurn) {
                                val nonOwnerUtterance = userTranscriptSnapshot().trim()
                                Log.w("JarvisService", "Turn completed by NON-OWNER: Suppressing response and logging ignored.")
                                val app = application as? JarvisApp
                                val loggedQuery = if (nonOwnerUtterance.isNotEmpty()) nonOwnerUtterance else "(Unrecognized voice)"
                                app?.chatRepository?.addTurn(
                                    userText = "[Non-Owner Voice]: $loggedQuery",
                                    jarvisText = "[IGNORED] Voice not recognized as owner"
                                )
                                audioPlayer?.flush()
                                synchronized(voiceTurnGate) {
                                    if (!voiceTurnGate.isCurrent(completedTurn)) return
                                    synchronized(currentTurnAssistantText) { currentTurnAssistantText.clear() }
                                    synchronized(currentTurnUserText) { currentTurnUserText.clear() }
                                    _liveAssistantResponse.value = ""
                                    _liveUserTranscript.value = ""
                                }
                                processPendingToolCalls(completedTurn, verified = false)
                                setConversationState(ConversationState.IDLE)
                                return
                            }

                            val userUtterance = userTranscriptSnapshot().trim()
                            val assistantText = currentTurnAssistantText.toString().lowercase(Locale.ROOT)
                            val isConfused = assistantText.contains("not understand") ||
                                    assistantText.contains("didn't understand") ||
                                    assistantText.contains("don't understand") ||
                                    assistantText.contains("couldn't understand") ||
                                    assistantText.contains("sorry, i can't") ||
                                    assistantText.contains("i'm not sure")

                            // Never derive a device action from assistant output. An accepted tool
                            // reserves the turn before its coroutine starts, including queued calls.
                            if (!hasExecutedCommandInCurrentTurn && userUtterance.isNotEmpty() && !isAutonomousTaskRunning) {
                                if (isConfused || assistantText.contains("అర్థం కాలేదు") || assistantText.contains("తెలియదు")) {
                                    Evolution.record(applicationContext, Area.topic(userUtterance), Outcome.UNANSWERED)
                                }
                                checkAndExecuteCommand(userUtterance, deviceOnly = isConfused, turnId = completedTurn)
                            }

                            // Only retire calls belonging to this completed turn.
                            pendingToolCalls.removeIf { it.turnId == completedTurn }

                            if (!lastCompletedTaskSummary.isNullOrBlank()) {
                                val summaryToSpeak = lastCompletedTaskSummary
                                lastCompletedTaskSummary = null
                                val isLive = liveWebSocket?.isSessionReady() == true
                                if (!preferences.isSilentExecutionMode && !isLive && assistantTurnText.isBlank() &&
                                    audioPlayer?.isPlaying() != true) {
                                    Log.i("JarvisService", "Speaking local confirmation")
                                    tts?.speak(com.jarvis.assistant.ultron.UltronPersonality.spoken(summaryToSpeak.orEmpty()), TextToSpeech.QUEUE_FLUSH, null, "task_done")
                                }
                            }

                            val engineStatus = com.jarvis.assistant.automation.agent.AgentTaskEngine.current()?.status
                            if (isAutonomousTaskRunning && engineStatus == com.jarvis.assistant.automation.agent.AgentTaskEngine.State.COMPLETED) {
                                Log.i("JarvisService", "Task engine already verified completion; skipping another automatic continuation")
                                isAutonomousTaskRunning = false
                                autonomousStepCount = 0
                                autonomousLoopJob?.cancel()
                                autonomousLoopJob = null
                            }

                            // Do NOT reset autonomous task state on turn completion!
                            // Autonomous tasks span across multiple turns (e.g. download -> open -> onboarding -> phone entry -> OTP -> setup complete).
                            // The autonomous task ONLY completes when:
                            // 1. Gemini explicitly calls `task_completed(summary=...)`
                            // 2. The user explicitly gives a cancel/stop command ("stop", "ruko", "cancel")
                            // 3. Safety cap of MAX_AUTONOMOUS_STEPS (25) is reached.
                            if (isAutonomousTaskRunning && autonomousStepCount >= autonomousTaskStepLimit()) {
                                Log.w("JarvisService", "Autonomous task reached its step safety cap (${autonomousTaskStepLimit()}). Terminating loop safety.")
                                autonomousHardStop = true
                                isAutonomousTaskRunning = false
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.recordCompletionEvidence(
                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.SAFETY_LIMIT,
                                    "Reached the current action batch limit; the original task is preserved and can resume from a fresh screen."
                                )
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.failCurrentStep(
                                    "Reached the current action batch limit. Say continue to resume this same task from a fresh screen.",
                                    blocked = true
                                )
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.setState(
                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.State.BLOCKED
                                )
                                autonomousStepCount = 0
                                autonomousLoopJob?.cancel()
                                autonomousLoopJob = null
                            } else if (isAutonomousTaskRunning) {
                                val response = currentTurnAssistantText.toString().trim().ifBlank { "The Instagram bulk task is still in progress." }
                                val needsUserDecision = assistantNeedsUserDecision(response)
                                val continuationLimit = 25
                                if (!autonomousWaitingForUser && !needsUserDecision && autonomousContinuationAttempts < continuationLimit) {
                                    autonomousContinuationAttempts++
                                    val attempt = autonomousContinuationAttempts
                                    autonomousLoopJob?.cancel()
                                    val speechAtTurnEnd = lastUserSpeechDetectedTime
                                    autonomousLoopJob = serviceScope.launch {
                                        // The model can finish its turn before the device finishes playing the queued audio.
                                        // Sending a continuation during playback makes Gemini interrupt its own speech.
                                        var quietSince = 0L
                                        val waitStartedAt = System.currentTimeMillis()
                                        while (isActive && System.currentTimeMillis() - waitStartedAt < 90_000L) {
                                            if (!isAutonomousTaskRunning || lastUserSpeechDetectedTime > speechAtTurnEnd ||
                                                liveWebSocket?.isSessionReady() != true) {
                                                Log.i("JarvisService", "Auto-resume cancelled because the task/session changed or the user spoke")
                                                return@launch
                                            }
                                            val playbackActive = audioPlayer?.isPlaying() == true || tts?.isSpeaking == true ||
                                                _conversationState.value == ConversationState.SPEAKING
                                            if (playbackActive) {
                                                quietSince = 0L
                                            } else if (quietSince == 0L) {
                                                quietSince = System.currentTimeMillis()
                                            } else if (System.currentTimeMillis() - quietSince >= 350L) {
                                                break
                                            }
                                            kotlinx.coroutines.delay(100L)
                                        }
                                        if (!isActive || System.currentTimeMillis() - waitStartedAt >= 90_000L) {
                                            Log.w("JarvisService", "Auto-resume timed out waiting for speech playback to finish")
                                            return@launch
                                        }
                                        if (com.jarvis.assistant.automation.agent.AgentTaskEngine.current()?.status in setOf(
                                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.COMPLETED,
                                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.FAILED,
                                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.CANCELLED,
                                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.BLOCKED
                                            )) {
                                            isAutonomousTaskRunning = false
                                            return@launch
                                        }
                                        if (isAutonomousTaskRunning && !isExecutingTool && activeToolJobs.isEmpty() &&
                                            pendingToolCalls.isEmpty() && lastUserSpeechDetectedTime <= speechAtTurnEnd &&
                                            liveWebSocket?.isSessionReady() == true) {
                                            val backgroundStep = com.jarvis.assistant.automation.features.TaskTools.backgroundStep(applicationContext)
                                            val screenWaitStarted = System.currentTimeMillis()
                                            while (!backgroundStep && isActive && isAutonomousTaskRunning && !displayAwake.get()) {
                                                if (System.currentTimeMillis() - screenWaitStarted > 10 * 60_000L) {
                                                    Log.i("JarvisService", "Screen stayed off. The saved plan is paused and was not continued.")
                                                    return@launch
                                                }
                                                kotlinx.coroutines.delay(500L)
                                            }
                                            if (!isActive || !isAutonomousTaskRunning || (!backgroundStep && !displayAwake.get())) return@launch
                                            var uiWait: com.jarvis.assistant.vision.UiWaitResult? = null
                                            val uiWaitDeadline = System.currentTimeMillis() + 45_000L
                                            while (!backgroundStep && isActive && isAutonomousTaskRunning && System.currentTimeMillis() < uiWaitDeadline &&
                                                lastUserSpeechDetectedTime <= speechAtTurnEnd && uiWait?.ready != true) {
                                                if (!com.jarvis.assistant.automation.agent.AgentTaskEngine.awaitIfRunnable()) return@launch
                                                val expectedPackage = expectedPackageForTask(autonomousTaskGoal)
                                                uiWait = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                                                    .waitForUiState(expectedPackage = expectedPackage, timeoutMs = 8_000L)
                                                if (!uiWait.ready) {
                                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.updateActivity(
                                                        "Waiting for a stable screen before continuing: ${uiWait.reason}",
                                                        com.jarvis.assistant.automation.agent.AgentTaskEngine.State.WAITING_FOR_UI
                                                    )
                                                }
                                            }
                                            if (!isActive || !isAutonomousTaskRunning || lastUserSpeechDetectedTime > speechAtTurnEnd) return@launch
                                            val observedScreen = uiWait?.let { wait ->
                                                com.jarvis.assistant.vision.UiGroundingEngine().formatElementsSummary(wait.elements, wait.root)
                                            }.orEmpty()
                                            if (!backgroundStep && uiWait?.ready != true) {
                                                com.jarvis.assistant.automation.agent.AgentTaskEngine.failCurrentStep(
                                                    "The UI did not become stable within 45 seconds; task needs a fresh strategy."
                                                )
                                            }
                                            Log.i("JarvisService", "Auto-resuming task after speech playback ended (attempt $attempt)")
                                            autoResumeAwaitingResponse = true
                                            isAutonomousContinuationTurn = true
                                            synchronized(autonomousAudioLock) {
                                                autonomousAudioBuffer.clear()
                                                autonomousAudioBufferBytes = 0
                                            }
                                            liveWebSocket?.sendClientContent(
                                                "Continue the existing task from the fresh phone state; this is an automatic continuation, not a new user command. " +
                                                    "Do not quote, paraphrase, repeat, or summarize previous assistant messages; use task state and this fresh screen only. " +
                                                    "UI readiness: ${uiWait?.reason ?: "not observed"}. " +
                                                    "Latest accessibility observation: ${observedScreen.take(5000)}. " +
                                                    "Use the current observation to select the next safe plan step or recover/replan if the screen changed. " +
                                                    "Do not repeat verified steps, do not ask the user to say continue, and never claim completion without local verification. " +
                                                "Keep the phone quiet while continuing: do not narrate each click, inspection, scroll, or repeated blocker. The task start was already acknowledged. Speak only for a new material milestone, a genuine user decision that is required, or one final verified result. Never repeat the same status wording. " +
                                                    "If a genuine clarification or permission is required, explain the blocker and wait for the user's answer."
                                            )
                                        }
                                    }
                                } else if (autonomousWaitingForUser || needsUserDecision) {
                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.failCurrentStep(
                                        "The assistant requested user clarification or confirmation.", blocked = true
                                    )
                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.setState(
                                        com.jarvis.assistant.automation.agent.AgentTaskEngine.State.BLOCKED
                                    )
                                } else {
                                    Log.w("JarvisService", "Auto-resume limit reached; stopping task to avoid an unattended loop")
                                    isAutonomousTaskRunning = false
                                    com.jarvis.assistant.automation.agent.AgentTaskEngine.failCurrentStep(
                                        "Automatic continuation limit reached without verified completion.", blocked = true
                                    )
                                    serviceScope.launch { _events.emit("The task is blocked because it did not reach a verified result within the automatic recovery limit.") }
                                }
                            }
                            if (voiceTurnGate.requestFinalization(completedTurn)) finishAfterPlayback()
                        }

                        override fun onError(message: String, isFatal: Boolean, errorCode: String?) {
                            if (!isCurrentAudioSession()) return
                            Evolution.record(applicationContext, Area.VOICE, Outcome.CONNECTION)
                            Log.e("JarvisService", "GeminiLive onError: fatal=$isFatal, code=$errorCode")
                            updateNotification()
                            if(errorCode!="DNS_ERROR" && errorCode!="CONNECTION_ERROR") serviceScope.launch { _events.emit(message) }
                            when (errorCode) {
                                "DNS_ERROR" -> {
                                    _liveError.value=JarvisLiveError(title="NETWORK • DNS",message=message,
                                        errorCode="DNS_ERROR",actionText="RECONNECT")
                                }
                                "API_KEY_INVALID" -> {
                                    _liveError.value = JarvisLiveError(
                                        title = "API KEY INVALID",
                                        message = "Google rejected your Gemini API key (400/403). Please verify and enter a valid API key in Settings.",
                                        errorCode = "API_KEY_INVALID",
                                        actionText = "OPEN SETTINGS"
                                    )
                                }
                                "API_KEY_MISSING" -> {
                                    _liveError.value = JarvisLiveError(
                                        title = "API KEY MISSING",
                                        message = "No Gemini API key found. Enter your BYOK key in Settings to activate ULTRON.",
                                        errorCode = "API_KEY_MISSING",
                                        actionText = "OPEN SETTINGS"
                                    )
                                }
                                "QUOTA_EXCEEDED" -> {
                                    _liveError.value = JarvisLiveError(
                                        title = "API QUOTA EXHAUSTED",
                                        message = "Gemini API quota or rate limit exceeded. Please check your Google AI Studio plan.",
                                        errorCode = "QUOTA_EXCEEDED",
                                        actionText = "CHECK PLAN"
                                    )
                                }
                                else -> {
                                    if (isFatal) {
                                        _liveError.value = JarvisLiveError(
                                            title = "CONNECTION FAILED",
                                            message = message,
                                            errorCode = errorCode ?: "FATAL_ERROR",
                                            actionText = "RETRY"
                                        )
                                    } else if (_liveError.value == null) {
                                        _liveError.value = JarvisLiveError(
                                            title = "CONNECTION DROP",
                                            message = message,
                                            errorCode = "CONNECTION_ERROR",
                                            actionText = "RECONNECT"
                                        )
                                    }
                                }
                            }
                        }

                        override fun onToolCall(callId: String, name: String, args: JSONObject) {
                            if (!isCurrentAudioSession()) return
                            if (waitingForInterruptedTurn()) return
                            val socket = liveWebSocket ?: return
                            val turn = voiceTurnGate.current()
                            if (voiceTurnGate.isSealed(turn) && !isAutonomousTaskRunning) {
                                socket.sendToolResponse(callId, name, JSONObject().put("error", "This voice turn has already ended."))
                                return
                            }
                            val request = PendingToolCall(callId, name, args, turn, socket, userTranscriptSnapshot())
                            if (!voiceTurnGate.isCurrent(turn)) return
                            hasExecutedCommandInCurrentTurn = true
                            if (!voiceTurnGate.authorized(turn, ownerCheckRequired())) {
                                if (!hasSpeechInCurrentUtterance && request.transcript.isBlank()) {
                                    socket.sendToolResponse(callId, name, JSONObject().put("error", "No verified user request."))
                                    return
                                }
                                Log.w("JarvisService", "Tool queued pending owner verification: $name")
                                pendingToolCalls.add(request)
                                // Close the add-versus-verify race without draining a newer turn.
                                if (!voiceTurnGate.isCurrent(turn)) pendingToolCalls.remove(request)
                                else if (voiceTurnGate.authorized(turn, ownerCheckRequired())) processPendingToolCalls(turn, verified = true)
                                else if (voiceTurnGate.isSealed(turn)) processPendingToolCalls(turn, verified = false)
                                return
                            }
                            handleToolCallExecution(request)
                        }
                    }
                ).apply {
                    setMicrophoneMuted(audioRecorder?.isMuted?.get() ?: preferences.isMicMuted)
                    connect(serviceScope)
                }
            }
            // Gemini's initial setup is immutable. Coalesce switch changes and refresh the
            // socket at an idle boundary, retaining the microphone and owner verification.
            JvaPlugins.revision.collectLatest { revision ->
                if (revision == initialRevision) return@collectLatest
                delay(450)
                val socket = liveWebSocket ?: return@collectLatest
                val updated = generateCurrentSystemPrompt()
                while (isActive && _isSessionOn.value && liveWebSocket === socket) {
                    val done = withContext(Dispatchers.Main) {
                        if (!_isSessionOn.value || liveWebSocket !== socket) true
                        else if (!canRefreshPlugins() || !socket.isSessionReady()) false
                        else {
                            socket.promptProvider = { updated }
                            socket.disconnect()
                            socket.connect(serviceScope)
                            true
                        }
                    }
                    if (done) break
                    delay(250)
                }
            }
        }

        var observedSocket: GeminiLiveWebSocket? = null
        var observedRoute: GeminiLiveWebSocket.AudioRoute? = null
        val capture = AudioRecorder { chunk, amplitude, frequencyData ->
            val capturedAt = SystemClock.elapsedRealtime()
            if (isCurrentAudioSession()) {
                val now = System.currentTimeMillis()
                val socket = liveWebSocket
                val route = socket?.captureAudioRoute()
                if (!isCurrentAudioSession()) return@AudioRecorder
                if (socket !== observedSocket || route !== observedRoute) {
                    headsetOnset.clear()
                    speakerBargeInGate.reset()
                    observedSocket = socket
                    observedRoute = route
                }
                if (chunk.isEmpty()) {
                    startupBuffer.close()
                    socket?.discardPendingAudio()
                }

                // Acoustic Echo Decay Protection (AEDP):
                // For 250ms after the hardware buffer drains, discard mic chunks so room reverberation
                // does not bounce into Gemini Live and cause false self-interruption.
                if (!speakerBargeInCapture && lastPlaybackEndTime > 0L &&
                    android.os.SystemClock.elapsedRealtime() - lastPlaybackEndTime < 250L) {
                    speakerBargeInGate.reset()
                    consecutiveVoicedFrames = 0
                    return@AudioRecorder
                }

                // Assistant is speaking / AudioTrack or TTS is actively playing:
                val isSpeakerActive = (audioPlayer?.isPlaying() == true) || (tts?.isSpeaking == true) ||
                        (_conversationState.value == ConversationState.SPEAKING)

                if (isSpeakerActive) {
                    val hasHeadset = headsetAudioRouter?.isHeadsetConnected() == true
                    // Preserve the headset path; loudspeaker requires active AEC and a sustained
                    // near-end speech candidate rather than blindly forwarding playback echo.
                    val ws = socket
                    startupBuffer.close()
                    ws?.discardPendingAudio()
                    val ready = route != null && ws?.isSessionReady() == true && tts?.isSpeaking != true
                    val onset = if (hasHeadset) {
                        speakerBargeInGate.reset()
                        if (!ready || amplitude <= 0.25f || chunk.isEmpty()) headsetOnset.clear()
                        else headsetOnset.addLast(chunk)
                        if (headsetOnset.size < 4) null else headsetOnset.toList().also { headsetOnset.clear() }
                    } else {
                        headsetOnset.clear()
                        speakerBargeInGate.offer(chunk, frequencyData, ambientNoiseFloor, playbackReferenceLevel,
                            ready && audioRecorder?.hasActiveEchoCancellation() == true)
                    }
                    if (onset != null && ws != null && route != null && ws.isSessionReady() &&
                        isCurrentAudioSession()) {
                        beginInterruption()
                        cancelAllActiveTools()
                        autonomousTaskGoal = ""
                        autoResumeAwaitingResponse = false
                        lastUserSpeechDetectedTime = now
                        hasSpeechInCurrentUtterance = true
                        totalVoicedFramesInCurrentUtterance = onset.size
                        consecutiveVoicedFrames = VAD_START_FRAMES
                        synchronized(currentUtteranceAudioStream) {
                            onset.forEach { currentUtteranceAudioStream.write(it) }
                        }
                        onset.forEachIndexed { i, pcm ->
                            ws.submitAudio(route, pcm, (capturedAt - (onset.size - 1 - i) * 20L).coerceAtLeast(0L))
                        }
                    }
                    // Unconfirmed playback-time microphone frames are never uploaded.
                    return@AudioRecorder
                }
                speakerBargeInGate.reset()

                headsetOnset.clear()
                // One sender preserves capture order. Startup frames may enter the first
                // attempt only; pending transport frames never cross attempts or mute.
                if (chunk.isNotEmpty() && isCurrentAudioSession()) {
                    if (socket == null) {
                        startupBuffer.offer(startupToken, chunk, capturedAt, SystemClock.elapsedRealtime())
                    } else if (route != null) {
                        val initial = startupBuffer.drainAndClose(startupToken, SystemClock.elapsedRealtime())
                        socket.submitAudio(route, chunk, capturedAt, initial)
                    } else {
                        startupBuffer.close()
                    }
                }

                // Track ambient noise floor adaptively when quiet
                if (amplitude < 0.10f) {
                    ambientNoiseFloor = (ambientNoiseFloor * 0.97f + amplitude * 0.03f).coerceIn(0.015f, 0.10f)
                }

                // Maintain pre-speech buffer of recent chunks (for smooth onset capture)
                synchronized(preSpeechRingBuffer) {
                    if (preSpeechRingBuffer.size >= 10) {
                        preSpeechRingBuffer.pollFirst()
                    }
                    preSpeechRingBuffer.addLast(chunk.copyOf())
                }

                // Dynamic voice threshold: responsive to normal conversational volume (0.035f)
                val voiceThreshold = maxOf(VAD_MIN_THRESHOLD, ambientNoiseFloor * VAD_NOISE_MULTIPLIER)

                if (amplitude > voiceThreshold) {
                    consecutiveVoicedFrames++
                    lastUserSpeechDetectedTime = now
                    _audioLevel.value = amplitude
                    _audioFrequency.value = frequencyData

                    // Declare speech start only after several consecutive voiced frames (not a short noise blip)
                    if (consecutiveVoicedFrames >= VAD_START_FRAMES) {
                        if (!hasSpeechInCurrentUtterance) {
                            beginOwnerTurn()
                            loopSuppressed = false
                            if (_conversationState.value != ConversationState.LISTENING) synchronized(currentTurnUserText) { currentTurnUserText.clear() }
                            currentTurnAssistantText.clear()
                            _liveUserTranscript.value = ""
                            _liveAssistantResponse.value = ""
                            hasExecutedCommandInCurrentTurn = false
                            totalVoicedFramesInCurrentUtterance = 0
                            synchronized(currentUtteranceAudioStream) {
                                currentUtteranceAudioStream.reset()
                                synchronized(preSpeechRingBuffer) {
                                    // The current frame is appended once after the onset block.
                                    for (preChunk in preSpeechRingBuffer.take((preSpeechRingBuffer.size - 1).coerceAtLeast(0))) {
                                        currentUtteranceAudioStream.write(preChunk)
                                    }
                                }
                            }
                        }
                        hasSpeechInCurrentUtterance = true
                        hasSignalledUtteranceEnd = false
                        totalVoicedFramesInCurrentUtterance++
                        // EARLY VOICE VERIFICATION: Verify owner as soon as we have enough voiced audio (300ms)
                        // This ensures verification completes BEFORE Gemini starts sending response audio
                        if (!isCurrentTurnOwnerVoiceVerified && preferences.isOwnerVoiceEnabled && preferences.hasOwnerVoiceProfile() && totalVoicedFramesInCurrentUtterance == 15) {
                            val verificationTurn = voiceTurnGate.current()
                            val audioSnapshot = synchronized(currentUtteranceAudioStream) { currentUtteranceAudioStream.toByteArray() }
                            if (audioSnapshot.size >= 16000 * 2 * 0.25) {
                                serviceScope.launch(Dispatchers.Default) {
                                    val match = com.jarvis.assistant.audio.OwnerVoiceManager.verifySpeakerAudio(audioSnapshot, preferences)
                                    if (ownerCheckRequired() && match.hasExtractedVector && (match.isMatch || match.distance < match.threshold * 1.35f)) {
                                        if (isCurrentAudioSession() && voiceTurnGate.confirm(verificationTurn, SystemClock.elapsedRealtime())) {
                                            Log.i("JarvisService", "Early owner voice match accepted for current turn")
                                            processPendingToolCalls(verificationTurn, verified = true)
                                        }
                                    } else if (match.hasExtractedVector && voiceTurnGate.isCurrent(verificationTurn)) {
                                        Log.w("JarvisService", "EARLY voice verification FAILED: Non-owner detected (dist=${match.distance}, thr=${match.threshold})")
                                        // Don't reject yet - let silence handler do final check with more audio
                                    }
                                }
                            }
                        }
                        synchronized(currentUtteranceAudioStream) {
                            if (currentUtteranceAudioStream.size() < 480000) {
                                currentUtteranceAudioStream.write(chunk)
                            }
                        }
                        if (_conversationState.value != ConversationState.LISTENING) {
                            setConversationState(ConversationState.LISTENING)
                        }
                    }
                } else {
                    // Gradual decrement instead of instant reset: one quiet 20ms frame won't kill voiced speech tracking
                    if (consecutiveVoicedFrames > 0) consecutiveVoicedFrames--
                    val silentDuration = now - lastUserSpeechDetectedTime
                    val endPause = com.jarvis.assistant.pro.TeluguCommands.pauseMs(
                        languageNeedsPause, totalVoicedFramesInCurrentUtterance, speakerBargeInCapture)

                    if (hasSpeechInCurrentUtterance && silentDuration < endPause) {
                        // Keep buffering inter-word pauses so Vosk receives natural continuous audio
                        synchronized(currentUtteranceAudioStream) {
                            if (currentUtteranceAudioStream.size() < 480000) {
                                currentUtteranceAudioStream.write(chunk)
                            }
                        }
                    }

                    if (_conversationState.value == ConversationState.LISTENING) {
                        _audioLevel.value = amplitude
                        _audioFrequency.value = frequencyData

                        // Match the same pause threshold used by the audio buffer.
                        if (silentDuration > endPause) {
                            if (speakerBargeInCapture && !hasSpeechInCurrentUtterance &&
                                userTranscriptSnapshot().isEmpty() && !waitingForInterruptedTurn()) {
                                speakerBargeInCapture = false
                            }
                            val verificationTurn = voiceTurnGate.current()
                            if (ownerCheckRequired()) {
                                if (voiceTurnGate.inheritLease(verificationTurn, SystemClock.elapsedRealtime())) {
                                    processPendingToolCalls(verificationTurn, verified = true)
                                } else if (!isCurrentTurnOwnerVoiceVerified) {
                                    val audioBytes = synchronized(currentUtteranceAudioStream) {
                                        currentUtteranceAudioStream.toByteArray()
                                    }
                                    if (audioBytes.size >= 16000 * 2 * 0.3) {
                                        val match = com.jarvis.assistant.audio.OwnerVoiceManager.verifySpeakerAudio(audioBytes, preferences)
                                        if (!isCurrentAudioSession() || !voiceTurnGate.isCurrent(verificationTurn)) return@AudioRecorder
                                        if (ownerCheckRequired() && match.hasExtractedVector && (match.isMatch || match.distance < match.threshold * 1.35f)) {
                                            if (voiceTurnGate.confirm(verificationTurn, SystemClock.elapsedRealtime())) {
                                                Log.i("JarvisService", "Owner voice match accepted for current turn")
                                                processPendingToolCalls(verificationTurn, verified = true)
                                            }
                                        } else if (voiceTurnGate.deny(verificationTurn)) {
                                            Log.w("JarvisService", "Owner voice not confirmed for current turn")
                                            processPendingToolCalls(verificationTurn, verified = false)
                                        }
                                    } else if (voiceTurnGate.deny(verificationTurn)) {
                                        processPendingToolCalls(verificationTurn, verified = false)
                                    }
                                }
                            }
                            if (!isCurrentAudioSession() || !voiceTurnGate.isCurrent(verificationTurn)) return@AudioRecorder

                            if (totalVoicedFramesInCurrentUtterance >= VAD_MIN_UTTERANCE_FRAMES || userTranscriptSnapshot().trim().isNotEmpty()) {
                                if (preferences.isOwnerVoiceEnabled && preferences.hasOwnerVoiceProfile() && !isCurrentTurnOwnerVoiceVerified) {
                                    Log.w("JarvisService", "Unverified speaker. Ignoring utterance.")
                                    audioPlayer?.flush()
                                    synchronized(voiceTurnGate) {
                                        if (!voiceTurnGate.isCurrent(verificationTurn)) return@AudioRecorder
                                        synchronized(currentTurnAssistantText) { currentTurnAssistantText.clear() }
                                        synchronized(currentTurnUserText) { currentTurnUserText.clear() }
                                        _liveUserTranscript.value = ""
                                        _liveAssistantResponse.value = ""
                                        hasSpeechInCurrentUtterance = false
                                        hasSignalledUtteranceEnd = false
                                        consecutiveVoicedFrames = 0
                                        totalVoicedFramesInCurrentUtterance = 0
                                        synchronized(currentUtteranceAudioStream) { currentUtteranceAudioStream.reset() }
                                    }
                                    setConversationState(ConversationState.IDLE)
                                    processPendingToolCalls(verificationTurn, verified = false)
                                    beginOwnerTurn()
                                } else {
                                    if (!hasSignalledUtteranceEnd) {
                                        hasSignalledUtteranceEnd = true
                                        // If screen capture is active, send one fresh snapshot right with the question
                                        if (com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value) {
                                            val snapshot = com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().captureSnapshotJpeg(60)
                                            if (snapshot != null && snapshot.isNotEmpty()) {
                                                liveWebSocket?.sendMediaChunk(snapshot)
                                            }
                                        }
                                    }
                                    setConversationState(ConversationState.THINKING)
                                    thinkingTimeoutJob?.cancel()
                                    thinkingTimeoutJob = serviceScope.launch {
                                        delay(15000)
                                        if (isCurrentAudioSession() && voiceTurnGate.isCurrent(verificationTurn) &&
                                            _conversationState.value == ConversationState.THINKING && (audioPlayer == null || !audioPlayer!!.isPlaying())) {
                                            Log.i("JarvisService", "Thinking timeout safety; returning to IDLE")
                                            setConversationState(ConversationState.IDLE)
                                            lastResponseTimedOut = true
                                            updateNotification()
                                            serviceScope.launch { _events.emit("ULTRON did not receive a reply. Check the connection and repeat your request.") }
                                        }
                                    }
                                }
                            } else {
                                // Short acoustic pop / ambient noise - return cleanly to IDLE
                                beginOwnerTurn()
                                hasSpeechInCurrentUtterance = false
                                hasSignalledUtteranceEnd = false
                                setConversationState(ConversationState.IDLE)
                            }
                        }
                    } else if (_conversationState.value == ConversationState.IDLE) {
                        _audioLevel.value = 0f
                    }
                }
            }
        }
        audioRecorder = capture
        capture.setMuted(preferences.isMicMuted)
        fun microphoneFailed() {
            if (!_isSessionOn.value || audioRecorder !== capture) return
            val locked = (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true
            _liveError.value = JarvisLiveError(
                title = "MICROPHONE UNAVAILABLE",
                message = if (locked) {
                    "Android blocked the microphone while the screen is locked. Unlock once, then say Ultron. The lock screen is not bypassed."
                } else {
                    "Check microphone access, close any other recorder and retry."
                },
                errorCode = "MICROPHONE_UNAVAILABLE", actionText = "RETRY"
            )
            fullStop(userPowerOff = false)
        }
        if (!capture.start(serviceScope) { serviceScope.launch(Dispatchers.Main) { microphoneFailed() } }) {
            microphoneFailed()
        }
    }

    private var lastHandledCommandText = ""
    @Volatile
    private var hasExecutedCommandInCurrentTurn = false

    // Holds a command that Jarvis heard but isn't confident enough about to run blindly
    // (e.g. a YouTube title that sounded too short/garbled). Cleared once the user
    // confirms or cancels it in a follow-up turn.
    @Volatile
    private var pendingGenericCommand: com.jarvis.assistant.automation.command.JarvisCommand? = null

    /**
     * Executes a tool call from Gemini. Called both from the direct onToolCall path
     * (when owner is already verified) and from processPendingToolCalls (after verification completes).
     */
    private fun handleToolCallExecution(request: PendingToolCall) {
        val (callId, name, args, turnId, originatingSocket, requestTranscript) = request
        if (liveWebSocket !== originatingSocket || !voiceTurnGate.authorized(turnId, ownerCheckRequired()) ||
            !originatingSocket.isToolCallCurrent(callId, name)) return
        val job = serviceScope.launch(Dispatchers.IO) {
            val thisJob = coroutineContext[Job]
            if (thisJob != null) activeToolJobs.add(thisJob)
            try {
                toolExecutionMutex.withLock {
                    if (!isActive || liveWebSocket !== originatingSocket ||
                        !voiceTurnGate.authorized(turnId, ownerCheckRequired()) ||
                        !originatingSocket.isToolCallCurrent(callId, name)) return@withLock
                    isExecutingTool = true
                    try {
                        // Web search and visual math call Gemini over the network and may need longer.
                        val needsLongTimeout = name == "web_search" || name == "solve_math_visual" ||
                            name == "look_and_answer" || name == "plan_task" ||
                            name == "run_goal" || name == "war_room" || name == "connector_status" ||
                            name == "synthesize_tool" ||
                            name.startsWith("code_") || name.startsWith("plugin_") || name == "qox_backend_report" ||
                            (name == "native_development" && args.optString("operation") == "discover_tools")
                        val toolTimeoutMs = when (name) {
                            "macro_manage", "smart_automation" -> 780_000L
                            "click_ui_element", "type_text", "scroll_screen", "press_key", "open_app", "open_website", "search_in_chrome" ->
                                if (displayAwake.get()) automationToolTimeoutMs() else 640_000L
                            "run_goal", "synthesize_tool" -> 95_000L
                            else -> if (needsLongTimeout) 50_000L else automationToolTimeoutMs()
                        }
                        withTimeout(toolTimeoutMs) {
                            val app = application as? JarvisApp ?: return@withTimeout

                val isAutomationTool = name in setOf(
                    "open_app", "open_website", "search_in_chrome",
                    "click_ui_element", "type_text", "scroll_screen", "press_key"
                )
                if (isAutomationTool && !com.jarvis.assistant.automation.UiAvailability.ready(this@JarvisConversationService)) {
                    // The old target may have moved. Wait for a real unlock, never tap stale coordinates.
                    val ready = com.jarvis.assistant.automation.UiAvailability.await(this@JarvisConversationService)
                    if (!ready || !isActive || autonomousHardStop || liveWebSocket !== originatingSocket ||
                        !voiceTurnGate.authorized(turnId, ownerCheckRequired()) ||
                        !originatingSocket.isToolCallCurrent(callId, name)) return@withTimeout
                    if (name in setOf("click_ui_element","type_text","scroll_screen","press_key")) {
                        originatingSocket.sendToolResponse(callId, name, JSONObject().put("success",false)
                            .put("message","Unlocked. No action performed. Inspect the current screen and continue the same goal."))
                        return@withTimeout
                    }
                }
                if (isAutomationTool && autonomousHardStop) {
                    Log.w("JarvisService", "Automation tool '$name' refused: hard stop is active.")
                    originatingSocket.sendToolResponse(callId, name, JSONObject().apply {
                        put("success", false)
                        put("autonomous_status", "STOPPED")
                        put("message", "STOPPED: automation was halted (repeated failures or too many steps). Do NOT call any more tools. Tell the user honestly, in one or two short sentences, what you actually completed and where you got stuck, then wait for their next instruction.")
                    })
                    return@withTimeout
                }
                // A single explicit phone control never needs an autonomous follow-up cycle.
                // Owner verification and the normal execution mutex still run before this path.
                if (!isAutonomousTaskRunning && name in setOf("scroll_screen", "press_key", "open_app",
                        "set_flashlight", "set_volume", "set_brightness") && args.optInt("app_number", 1) == 1) {
                    val parsed = CommandParser.parse(requestTranscript)
                    val direct = CommandParser.directCommand(parsed, name)
                    if (direct != null) {
                        val response = JSONObject()
                        val action = executeTurnCommand(app, direct, turnId, true) {
                            liveWebSocket === originatingSocket && originatingSocket.isToolCallCurrent(callId, name)
                        }
                        response.put("message", action.message)
                        response.put("success", action.success)
                        response.put("verified", action.verified)
                        response.put("duplicate", action.duplicate)
                        if (action.dispatched) Evolution.tool(app, name, action.success)
                        response.put("system_directive", "Report the actual result once. Do not retry or start another action.")
                        originatingSocket.sendToolResponse(callId, name, response)
                        return@withTimeout
                    }
                }
                if (isAutomationTool) {
                    if (preferences.isSilentExecutionMode) audioPlayer?.flush()
                    autonomousContinuationAttempts = 0
                        autonomousWaitingForUser = false
                    if (!isAutonomousTaskRunning) {
                        synchronized(autonomousSpokenFingerprints) {
                            autonomousSpokenFingerprints.clear()
                            autonomousSpokenUpdateCount = 0
                        }
                        isAutonomousTaskRunning = true
                        autonomousStepCount = 1
                        isGoogleFlowCreationTask = false
                        flowPromptVerified = false
                        flowGenerationVerified = false
                        lastVerifiedFlowPrompt = ""
                        val userText = requestTranscript.trim()
                        autonomousTaskGoal = if (userText.isNotEmpty()) userText else "Complete $name automation task"
                        com.jarvis.assistant.automation.agent.AgentTaskEngine.begin(autonomousTaskGoal, "gemini-live-tools")
                        bulkEndOfListVerified = false
                        bulkNoProgressScrollCount = 0
                        lastBulkScreenSignature = null
                        val activeRoot = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance?.getActiveRootNode()
                        val activeElements = com.jarvis.assistant.vision.UiGroundingEngine().scanScreen(activeRoot)
                        isGoogleFlowCreationTask = com.jarvis.assistant.vision.UiGroundingEngine().isGoogleFlowSurface(activeElements) &&
                            isFlowCreationIntent(autonomousTaskGoal)
                        Log.i("JarvisService", "Started autonomous task loop with goal: '$autonomousTaskGoal'")
                    } else {
                        autonomousStepCount++
                        Log.i("JarvisService", "Autonomous task advancing to step $autonomousStepCount")
                    }
                }

                if (name in setOf("click_ui_element", "type_text", "scroll_screen", "press_key")) {
                    val expectedPackage = expectedPackageForTask(autonomousTaskGoal)
                    val activePackage = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                        ?.getActiveRootNode()?.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
                    if (expectedPackage != null && !activePackage.contains(expectedPackage)) {
                        Log.w("JarvisService", "Blocked stale cross-app action '$name': task expects '$expectedPackage', foreground is '$activePackage'.")
                        val screenSummary = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance().inspectScreen(waitForContent = true)
                        val mismatchResult = JSONObject().apply {
                            put("success", false)
                            put("verified", false)
                            put("message", "Action blocked because the foreground app does not match the user's current task. Expected an app matching '$expectedPackage', but the current app is '$activePackage'. Reopen the intended app and inspect it before continuing.")
                            put("current_screen_elements", screenSummary)
                        }
                        originatingSocket.sendToolResponse(callId, name, mismatchResult)
                        return@withTimeout
                    }
                }

                Log.i("JarvisService", "Handling native toolCall: $name")
                val result = JSONObject()

                when (name) {
                    "native_development" -> {
                        val operation = args.optString("operation", "")
                        val request = requestTranscript.trim()
                        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
                        val native = com.jarvis.assistant.pro.NativeCandidate
                        if (com.jarvis.assistant.pro.VoiceBuild.reportOnly(request) &&
                            operation !in setOf("read_source","discover_tools","discover_features","plan_features")) {
                            val locked = keyguard?.isDeviceLocked == true
                            result.put("success", !locked)
                            result.put("message", if (locked) "Unlock to read the ULTRON error report."
                                else com.jarvis.assistant.pro.VoiceBuild.localReport(applicationContext))
                            result.put("system_directive","Read-only diagnostics. Briefly summarize recorded issues in the user's language. Do not open the builder, generate changes or run any further tools.")
                        } else if (operation == "discover_tools" && request.isNotBlank() && request.length <= 6000) {
                            try {
                                val report = com.jarvis.assistant.util.WebSearchEngine.discoverTools(
                                    request, args.optString("search_keywords", request), args.optInt("page", 1))
                                result.put("success", report.error == null)
                                result.put("verified", false)
                                result.put("message", report.answer.ifBlank { report.error ?: "No results." })
                                result.put("sources", org.json.JSONArray().apply {
                                    report.sources.forEach { source -> put(JSONObject().put("title", source.title).put("url", source.uri)) }
                                })
                                result.put("untrusted_content", true)
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) {
                                result.put("success", false)
                                result.put("message", e.message ?: "Tool discovery failed.")
                            }
                        } else if (operation == "create_plugin" && request.isNotBlank() && request.length <= 6000) {
                            if (keyguard?.isDeviceLocked == true) {
                                result.put("success", false)
                                result.put("message", "Unlock before creating the requested plugin.")
                            } else {
                                val category = args.optString("plugin_category", "tools")
                                    .takeIf { it in setOf("tools", "apps", "games", "skills", "coding") } ?: "tools"
                                val screen = com.jarvis.assistant.ui.part12.PluginBuilderActivity::class.java
                                val intent = Intent(this@JarvisConversationService, screen)
                                    .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_PLUGIN_REQUEST, request)
                                    .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_PLUGIN_CATEGORY, category)
                                val launched = withContext(Dispatchers.Main) {
                                    com.jarvis.assistant.util.ActivityLauncherHelper.startActivitySafely(this@JarvisConversationService, intent)
                                }
                                result.put("success", launched)
                                result.put("verified", false)
                                result.put("message", if (launched) "Plugin creation requested. The builder will generate the draft using configured coding keys. No plugin installation or runtime test verified."
                                    else "Could not open Plugin Builder.")
                                result.put("system_directive", "Do not click install or execution confirmation buttons. Do not claim the plugin was created until the builder reports that.")
                            }
                        } else if (operation in setOf("discover_features", "plan_features") && request.isNotBlank() && request.length <= 6000) {
                            try {
                                val report = if (operation == "discover_features") native.featureDiscoveryReport()
                                    else native.featurePlanReport(args.optString("feature_ids", ""))
                                result.put("success", true)
                                result.put("verified", false)
                                result.put("message", report)
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) {
                                result.put("success", false)
                                result.put("message", e.message ?: "Read-only feature planning failed.")
                            }
                        } else if (operation == "prepare_features" && request.isNotBlank() && request.length <= 6000) {
                            try {
                                val selected = native.resolveSelectedFeatures(request, args.optString("feature_ids", ""))
                                val screen = com.jarvis.assistant.ui.part12.PluginBuilderActivity::class.java
                                val intent = Intent(this@JarvisConversationService, screen)
                                    .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_VOICE_OPERATION, "add_feature")
                                    .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_VOICE_REQUEST, request)
                                    .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_FEATURE_IDS, selected.ids.joinToString(","))
                                val queued = com.jarvis.assistant.pro.VoiceBuild.accept(applicationContext, intent)
                                result.put("success", queued)
                                result.put("verified", false)
                                result.put("message", if (queued)
                                    "Started in the background. Check Development for test results. Publishing requires authorization."
                                    else "Unlock the phone, check GitHub and the coding provider, and make sure no build is active.")
                                result.put("system_directive", "Tell the user once, in Telugu, that it started by itself if success is true. Do not open a screen, do not ask for permission, and do not claim the update is installed.")
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Exception) {
                                result.put("success", false)
                                result.put("message", e.message ?: "Feature selection failed.")
                            }
                        } else if (operation !in native.voiceOperations || request.isBlank() || request.length > 6000) {
                            result.put("success", false)
                            result.put("message", "An explicit spoken native development request (up to 6000 characters) is required. Ask the user to repeat it.")
                        } else {
                            val screen = com.jarvis.assistant.ui.part12.PluginBuilderActivity::class.java
                            val path = native.voicePath(args.optString("path", ""), operation == "read_source")
                            val intent = Intent(this@JarvisConversationService, screen)
                                .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_VOICE_OPERATION, operation)
                                .putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_VOICE_REQUEST, request)
                            if (path != null) intent.putExtra(com.jarvis.assistant.ui.part12.PluginBuilderActivity.EXTRA_VOICE_PATH, path)
                            val queued = operation != "read_source" && com.jarvis.assistant.pro.VoiceBuild.accept(applicationContext, intent)
                            if (queued) {
                                result.put("success", true)
                                result.put("verified", false)
                                result.put("message", "Started in the background. Check Development for test results. Publishing requires authorization.")
                                result.put("system_directive", "Tell the user once, in Telugu, that the upgrade started by itself. Do not open a screen, do not ask for permission, and do not claim it is installed.")
                            } else if (operation == "read_source") {
                                result.put("success", false)
                                result.put("message", "Reading source still needs the review screen. Say the change you want instead, and it can run without a window.")
                            } else {
                                result.put("success", false)
                                result.put("message", "Unlock the phone, check GitHub and the coding provider, and make sure no build is active.")
                            }
                        }
                    }
                    "open_app" -> {
                        val appName = args.optString("app_name", "")
                        val appNumber = if (args.has("app_number")) args.optInt("app_number", 1) else null

                        // 1. FAST PATH: Web platform tools (Google Flow, Runway, etc.) -> open directly in Chrome without scanning apps!
                        val directWebUrl = app.phoneControlManager.parseTargetUrl(appName)
                        if (directWebUrl != null) {
                            if (directWebUrl.contains("flow.google", ignoreCase = true) && isFlowCreationIntent(autonomousTaskGoal)) {
                                isGoogleFlowCreationTask = true
                            }
                            Log.i("JarvisService", "open_app: '$appName' is web platform, target URL: $directWebUrl")
                            val a11y = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                            val currentPkg = a11y?.getActiveRootNode()?.packageName?.toString() ?: ""
                            val isAlreadyInBrowser = currentPkg.contains("chrome", ignoreCase = true) || currentPkg.contains("browser", ignoreCase = true)
                            val now = System.currentTimeMillis()

                            // ANTI-RELOAD GUARD: If Chrome is ALREADY in foreground and website was opened within 20s, do not reload!
                            if (isAlreadyInBrowser && lastOpenedWebUrl == directWebUrl && (now - lastOpenedWebTime < 20_000L)) {
                                Log.i("JarvisService", "open_app: already on $directWebUrl in Chrome. Suppressing redundant re-open.")
                                val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                                val (ready, summary) = waitForWebDestination(orchestrator, directWebUrl)
                                result.put("success", ready)
                                result.put("verified", ready)
                                result.put("message", if (ready) "Destination observed. Continue from the fresh screen." else "Recent launch is unverified. Inspect the screen before continuing. Do not relaunch automatically.")
                                if (summary.isNotBlank()) result.put("current_screen_elements", summary)
                            } else {
                                lastOpenedWebUrl = directWebUrl
                                lastOpenedWebTime = now
                                val webLaunched = executeSerializedTaskMutation("open-url:$directWebUrl") {
                                    app.phoneControlManager.openUrlsInChromeTabs(listOf(directWebUrl))
                                }
                                result.put("success", webLaunched)
                                result.put("message", if (webLaunched) "Opened $directWebUrl in Chrome." else "Failed to open $directWebUrl.")
                                val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                                val (destinationReady, summary) = waitForWebDestination(orchestrator, directWebUrl)
                                if (summary.isNotBlank()) {
                                    result.put("current_screen_elements", summary)
                                } else {
                                    result.put("current_screen_elements", "Navigated to $directWebUrl. Use the latest available screen context; inspect_screen returns accessibility text unless Screen Share has a confirmed frame.")
                                }
                                if (!destinationReady) {
                                    result.put("message", "Navigation was requested, but Chrome has not yet confirmed the destination page. Wait and inspect the current screen before tapping or typing.")
                                }
                                result.put("verified", destinationReady)
                            }
                        } else {
                            // 2. Native app launch via AppLauncher
                            val expectedNativePackages = com.jarvis.assistant.util.AppLauncher.expectedPackages(this@JarvisConversationService, appName)
                            val launched = executeSerializedTaskMutation("open-app:$appName") {
                                com.jarvis.assistant.util.AppLauncher.launchApp(this@JarvisConversationService, appName, appNumber)
                            }
                            if (launched) {
                                Log.i("JarvisService", "open_app: launched native app '$appName'")
                                result.put("success", true)
                                result.put("message", "Launch requested for $appName; awaiting foreground verification.")
                                val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                                val startupWait = orchestrator.waitForUiState(
                                    expectedPackage = expectedNativePackages.singleOrNull() ?: expectedPackageForTask(appName),
                                    timeoutMs = 12_000L
                                )
                                val summary = com.jarvis.assistant.vision.UiGroundingEngine().formatElementsSummary(startupWait.elements, startupWait.root)
                                if (summary.isNotBlank()) {
                                    result.put("current_screen_elements", summary)
                                } else {
                                    result.put("current_screen_elements", "Launch requested. Foreground evidence is unavailable. Inspect before interacting.")
                                }
                                val foregroundPackage = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                                    ?.getActiveRootNode()?.packageName?.toString().orEmpty()
                                val appVerified = startupWait.ready && foregroundPackage in expectedNativePackages
                                result.put("verified", appVerified)
                                result.put("success", appVerified)
                                result.put("message", if (appVerified) "Opened $appName app." else "Launch requested but not verified. Unlock the device or check Accessibility and inspect the current screen.")
                                val spotifyPlaybackRequest = expectedPackageForTask(autonomousTaskGoal) == "spotify" &&
                                    listOf("play", "bajao", "chalao", "gaana chala", "gana chala")
                                        .any { autonomousTaskGoal.contains(it, ignoreCase = true) }
                                if (appVerified && spotifyPlaybackRequest && appName.contains("spotify", ignoreCase = true)) {
                                    val playback = orchestrator.runSpotifySmartSearch(autonomousTaskGoal)
                                    result.put("success", playback.success)
                                    result.put("verified", playback.verified ?: false)
                                    result.put("message", playback.message)
                                    if (playback.currentStateSummary.isNotBlank()) {
                                        result.put("current_screen_elements", playback.currentStateSummary)
                                    }
                                }
                            } else {
                                result.put("success", false)
                                result.put("message", "Could not find or open $appName.")
                            }
                        }
                    }

                    "open_website" -> {
                        val targetUrls = mutableListOf<String>()
                        val jsonUrls = args.optJSONArray("urls")
                        if (jsonUrls != null) {
                            for (i in 0 until jsonUrls.length()) {
                                val u = jsonUrls.getString(i).trim()
                                if (u.isNotEmpty()) targetUrls.add(u)
                            }
                        }
                        val query = args.optString("query", "").trim()
                        if (query.isNotEmpty()) {
                            val extracted = app.phoneControlManager.extractUrlsFromText(query)
                            for (u in extracted) {
                                if (!targetUrls.contains(u)) targetUrls.add(u)
                            }
                            if (targetUrls.isEmpty()) {
                                val single = app.phoneControlManager.parseTargetUrl(query)
                                if (single != null) targetUrls.add(single)
                            }
                        }
                        if (targetUrls.isEmpty() && query.isNotBlank()) {
                            targetUrls.add("https://www.google.com/search?q=${Uri.encode(query)}")
                        }
                        val primaryUrl = targetUrls.firstOrNull() ?: ""
                        if (targetUrls.any { it.contains("flow.google", ignoreCase = true) } && isFlowCreationIntent(autonomousTaskGoal)) {
                            isGoogleFlowCreationTask = true
                        }
                        val a11y = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                        val currentPkg = a11y?.getActiveRootNode()?.packageName?.toString() ?: ""
                        val isAlreadyInBrowser = currentPkg.contains("chrome", ignoreCase = true) || currentPkg.contains("browser", ignoreCase = true)
                        val now = System.currentTimeMillis()

                        // ANTI-RELOAD LOOP GUARD: If Chrome is ALREADY in foreground and website was launched within 20 seconds,
                        // do NOT re-fire Intent to reload Chrome! Give Chrome time to render and inspect the screen!
                        if (isAlreadyInBrowser && primaryUrl.isNotBlank() && lastOpenedWebUrl == primaryUrl && (now - lastOpenedWebTime < 20_000L)) {
                            Log.i("JarvisService", "open_website: already on $primaryUrl in Chrome. Suppressing redundant reload.")
                            val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                            val (ready, summary) = waitForWebDestination(orchestrator, primaryUrl)
                            result.put("success", ready)
                            result.put("verified", ready)
                            result.put("message", if (ready) "Destination observed. Continue from the fresh screen." else "Recent launch is unverified. Inspect the screen before continuing. Do not relaunch automatically.")
                            if (summary.isNotBlank()) result.put("current_screen_elements", summary)
                        } else {
                            if (primaryUrl.isNotBlank()) {
                                lastOpenedWebUrl = primaryUrl
                                lastOpenedWebTime = now
                            }
                            val ok = executeSerializedTaskMutation("open-urls") {
                                app.phoneControlManager.openUrlsInChromeTabs(targetUrls)
                            }
                            result.put("success", ok)
                            if (ok) {
                                result.put("message", if (targetUrls.size > 1) "Opened ${targetUrls.size} websites in separate Chrome tabs: ${targetUrls.joinToString(", ")}." else "Opened ${targetUrls.firstOrNull() ?: "website"} in Chrome.")
                                val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                                val (destinationReady, summary) = waitForWebDestination(orchestrator, primaryUrl)
                                if (summary.isNotBlank()) {
                                    result.put("current_screen_elements", summary)
                                }
                                if (!destinationReady) {
                                    result.put("message", "Navigation was requested, but Chrome has not confirmed the destination page yet. Wait and inspect before acting.")
                                }
                            } else {
                                result.put("message", "Could not open the requested websites.")
                            }
                        }
                    }

                    "search_in_chrome" -> {
                        val query = args.optString("query", "").trim()
                        val extracted = app.phoneControlManager.extractUrlsFromText(query)
                        if (extracted.isNotEmpty()) {
                            val ok = executeSerializedTaskMutation("open-search-results") {
                                app.phoneControlManager.openUrlsInChromeTabs(extracted)
                            }
                            result.put("success", ok)
                            result.put("message", if (extracted.size > 1) "Opened ${extracted.size} websites in separate Chrome tabs: ${extracted.joinToString(", ")}." else "Opened ${extracted.first()} in Chrome.")
                            delay(200)
                            val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                            val summary = orchestrator.inspectScreen(waitForContent = true)
                            if (summary.isNotBlank()) {
                                result.put("current_screen_elements", summary)
                            }
                        } else {
                            val targetUrl = app.phoneControlManager.parseTargetUrl(query)
                            val searchUrl = targetUrl ?: "https://www.google.com/search?q=${Uri.encode(query)}"
                            val ok = executeSerializedTaskMutation("open-search-url") {
                                app.phoneControlManager.openUrlsInChromeTabs(listOf(searchUrl))
                            }
                            result.put("success", ok)
                            result.put("message", if (targetUrl != null) "Opened $targetUrl in Chrome." else "Searched \"$query\" in Chrome.")
                            delay(200)
                            val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                            val summary = orchestrator.inspectScreen(waitForContent = true)
                            if (summary.isNotBlank()) {
                                result.put("current_screen_elements", summary)
                            }
                            if (targetUrl == null) {
                                result.put("action_required", "CRITICAL NEXT STEP: You are on the Google Search results page for \"$query\". Look at the search result links in current_screen_elements and IMMEDIATELY call click_ui_element with the link name or element_id to open the website! Do NOT claim you refined or created the video until you enter the website and submit the generation!")
                            }
                        }
                    }

                    "search_and_play_youtube" -> {
                        val query = args.optString("query", "").trim()
                        audioPlayer?.flush()
                        val apiKey = app.youTubePreferences.youtubeApiKey
                        val effectiveQuery = if (query.isBlank() || query.equals("video", ignoreCase = true) || query.equals("song", ignoreCase = true) || query.equals("a song", ignoreCase = true) || query.equals("songs", ignoreCase = true)) {
                            "song"
                        } else {
                            query
                        }
                        val resolvedSong = app.memoryManager.resolveSongQuery(effectiveQuery)
                        app.memoryManager.trackSongPlay(resolvedSong)
                        val playResult = com.jarvis.assistant.automation.youtube.YouTubeController.searchAndPlay(this@JarvisConversationService, resolvedSong, apiKey)
                        result.put("success", playResult.success)
                        result.put("message", playResult.message ?: if (playResult.success) "Playing $resolvedSong on YouTube." else "Could not play on YouTube.")
                    }

                    "search_youtube" -> {
                        val query = args.optString("query", "").trim()
                        val lower = query.lowercase()
                        val isPlayIntent = lower.startsWith("play ") ||
                                lower == "play" || lower == "video" || lower == "play video" ||
                                lower == "a video" || lower == "song" || lower == "play song" ||
                                lower == "a song" || lower == "music" ||
                                lower.contains(" chalao") || lower.contains(" bajao")
                        if (isPlayIntent) {
                            Log.i("JarvisService", "STRICT RULE INTERCEPTION: search_youtube called with play intent ('$query') -> rerouting to search_and_play_youtube!")
                            audioPlayer?.flush()
                            val apiKey = app.youTubePreferences.youtubeApiKey
                            val effectiveQuery = if (query.isBlank() || query.equals("video", ignoreCase = true) || query.equals("play video", ignoreCase = true) || query.equals("song", ignoreCase = true) || query.equals("play song", ignoreCase = true) || query.equals("a song", ignoreCase = true) || query.equals("songs", ignoreCase = true)) {
                                "song"
                            } else {
                                query.replace(Regex("(?i)^play\\s+"), "")
                            }
                            val resolvedSong = app.memoryManager.resolveSongQuery(effectiveQuery)
                            app.memoryManager.trackSongPlay(resolvedSong)
                            val playResult = com.jarvis.assistant.automation.youtube.YouTubeController.searchAndPlay(this@JarvisConversationService, resolvedSong, apiKey)
                            result.put("success", playResult.success)
                            result.put("message", playResult.message ?: if (playResult.success) "Playing $resolvedSong on YouTube." else "Could not play on YouTube.")
                        } else {
                            val searchResult = com.jarvis.assistant.automation.youtube.YouTubeController.searchYouTube(this@JarvisConversationService, query)
                            result.put("success", searchResult.success)
                            result.put("message", searchResult.message ?: "Opened YouTube search results.")
                        }
                    }

                    "youtube_accessibility_action" -> {
                        val action = args.optString("action", "").trim()
                        val a11y = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                        if (a11y != null) {
                            val actionOk = when (action) {
                                "skip_ad" -> a11y.skipAd()
                                "like" -> a11y.likeVideo()
                                "subscribe" -> a11y.subscribeChannel()
                                "open_channel" -> a11y.openChannel()
                                "fullscreen" -> a11y.toggleFullscreen()
                                "click_first" -> a11y.clickFirstVideoResult()
                                else -> false
                            }
                            result.put("success", actionOk)
                            result.put("message", if (actionOk) "Action '$action' executed." else "Could not perform action '$action'.")
                        } else {
                            result.put("success", false)
                            result.put("message", "Accessibility service is not enabled. Please enable it in Settings.")
                        }
                    }

                    "media_playback_control" -> {
                        val action = args.optString("action", "").trim()
                        val ok = com.jarvis.assistant.automation.youtube.YouTubeController.sendMediaKey(this@JarvisConversationService, action)
                        result.put("success", ok)
                        result.put("message", "Media action '$action' performed.")
                    }

                    "send_whatsapp_message" -> {
                        val recipient = args.optString("recipient_name", "").trim()
                        val message = args.optString("message", "").trim()
                        val appNumber = if (args.has("app_number")) args.optInt("app_number", 1) else null
                        val confirmed = args.optBoolean("confirmed", true)
                        audioPlayer?.flush()
                        val waResult = com.jarvis.assistant.util.WhatsAppMessenger.sendMessage(this@JarvisConversationService, recipient, message, appNumber, confirmed)
                        when (waResult) {
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.Success -> {
                                result.put("success", true) // WhatsApp opened and the send action was queued.
                                result.put("sent", false) // The asynchronous accessibility tap is not delivery proof.
                                result.put("message", "Opened WhatsApp for ${waResult.contactName} and queued the send action. Sending is not yet verified. Inspect the current chat; only report it sent if the outgoing message is visible, not while it remains a draft.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.RequiresConfirmation -> {
                                result.put("success", false)
                                result.put("requires_confirmation", true)
                                result.put("message", "Please confirm sending the WhatsApp message to ${waResult.contactName}.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.MultipleAppsFound -> {
                                result.put("success", false)
                                result.put("message", "Multiple WhatsApp apps found. Please specify WhatsApp 1 or 2.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.ContactNotFound -> {
                                result.put("success", false)
                                result.put("message", "Could not find contact ${waResult.name}.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.MultipleContactsFound -> {
                                result.put("success", false)
                                result.put("message", "Multiple contacts found for ${waResult.name}.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.MissingPermission -> {
                                result.put("success", false)
                                result.put("message", "Contacts permission not granted.")
                            }
                            is com.jarvis.assistant.util.WhatsAppMessenger.SendResult.Error -> {
                                result.put("success", false)
                                result.put("message", waResult.reason)
                            }
                        }
                    }

                    "whatsapp_call" -> {
                        val recipient = args.optString("recipient_name", "").trim()
                        val callType = args.optString("call_type", "voice").trim()
                        val appNumber = if (args.has("app_number")) args.optInt("app_number", 1) else null
                        val confirmed = args.optBoolean("confirmed", true)
                        audioPlayer?.flush()
                        val callResult = com.jarvis.assistant.util.WhatsAppMessenger.placeCall(this@JarvisConversationService, recipient, callType, appNumber, confirmed)
                        val (ok, msg) = when (callResult) {
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.Success -> Pair(true, "Calling ${callResult.contactName} on WhatsApp.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.RequiresConfirmation -> Pair(true, "Please confirm WhatsApp call to ${callResult.contactName}.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.MultipleAppsFound -> Pair(false, "Multiple WhatsApp apps found. Please specify WhatsApp 1 or 2.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.ContactNotFound -> Pair(false, "Could not find contact ${callResult.name}.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.MultipleContactsFound -> Pair(false, "Multiple contacts found for ${callResult.name}.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.MissingPermission -> Pair(false, "Contacts permission not granted.")
                            is com.jarvis.assistant.util.WhatsAppMessenger.CallResult.Error -> Pair(false, callResult.reason)
                        }
                        result.put("success", ok)
                        result.put("message", msg)
                    }

                    "call_contact" -> {
                        val contact = args.optString("contact_name", "").trim()
                        audioPlayer?.flush()
                        val callResult = com.jarvis.assistant.util.ContactCaller.callContact(this@JarvisConversationService, contact)
                        val (ok, msg) = when (callResult) {
                            is com.jarvis.assistant.util.ContactCaller.CallResult.Success -> Pair(true, "Calling ${callResult.contact.name}.")
                            is com.jarvis.assistant.util.ContactCaller.CallResult.NoMatch -> Pair(false, "Could not find contact $contact.")
                            is com.jarvis.assistant.util.ContactCaller.CallResult.MultipleMatches -> Pair(false, "Multiple contacts found for $contact.")
                            is com.jarvis.assistant.util.ContactCaller.CallResult.MissingContactsPermission -> Pair(false, "Contacts permission is not granted, so ULTRON cannot look up that saved contact.")
                            is com.jarvis.assistant.util.ContactCaller.CallResult.MissingCallPermission -> Pair(false, "Phone call permission is not granted.")
                            is com.jarvis.assistant.util.ContactCaller.CallResult.CallFailed -> Pair(false, "Could not place phone call.")
                        }
                        result.put("success", ok)
                        result.put("message", msg)
                    }

                    "set_volume", "set_brightness", "set_flashlight" -> {
                        val command = DeviceControlRouter.decode(name, args)
                        if (command == null) {
                            result.put("success", false)
                            result.put("message", "Invalid device control arguments. No action was taken.")
                            result.put("system_directive", "Ask the user if the requested setting is unclear. Do not guess a value.")
                        } else {
                            val action = executeTurnCommand(app, command, turnId, !isAutonomousTaskRunning) {
                                liveWebSocket === originatingSocket && originatingSocket.isToolCallCurrent(callId, name)
                            }
                            result.put("success", action.success)
                            result.put("message", action.message)
                            result.put("verified", action.verified)
                            result.put("duplicate", action.duplicate)
                            if (!action.dispatched || !action.verified) {
                                result.put("system_directive", "Report the actual result. Do not retry the same action automatically.")
                            }
                        }
                    }

                    "builtin_chrome_search" -> {
                        val query = args.optString("query", "").trim()
                        val searchExtracted = com.jarvis.assistant.util.BuiltInChromeEngine.searchAndExtract(query)
                        result.put("success", searchExtracted.isNotBlank())
                        result.put("result", searchExtracted)
                    }

                    "go_to_background" -> {
                        val userAskedForStandby = isExplicitStandbyCommand(requestTranscript)
                        if (!userAskedForStandby) {
                            result.put("success", false)
                            result.put("message", "REFUSED: The user's current request did not explicitly ask ULTRON to go to standby. Keep the conversation active and continue the requested task.")
                        } else if (isAutonomousTaskRunning) {
                            // Going to standby mid-task stopped the conversation and left the task unfinished.
                            result.put("success", false)
                            result.put("message", "REFUSED: a task is still running. Do NOT go to background. Continue the task, or tell the user honestly what is blocking it.")
                        } else {
                            minimizeToHomeScreen()
                            enterStandby(announce = false)
                            result.put("success", true)
                            result.put("message", "Sent ULTRON to background standby mode.")
                        }
                    }


                    "click_ui_element" -> {
                        val targetName = args.optString("target_name", "")
                        val elementId = if (args.has("element_id")) args.optInt("element_id") else null
                        val isToggle = args.optBoolean("is_toggle", false)
                        val desc = args.optString("description", "")
                        val x = if (args.has("x")) args.optInt("x") else null
                        val y = if (args.has("y")) args.optInt("y") else null
                        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                        val activeRootForBatch = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance?.getActiveRootNode()
                        val hasExplicitInstagramUnlike = activeRootForBatch?.packageName?.toString()?.contains("instagram", true) == true &&
                            com.jarvis.assistant.vision.UiGroundingEngine().scanScreen(activeRootForBatch).any {
                                it.isClickable && it.primaryLabel.trim().startsWith("Unlike", true)
                            }
                        val actionRes = if (isInstagramBulkTask() && hasExplicitInstagramUnlike) {
                            orchestrator.runInstagramBulkUnlike(autonomousTaskGoal)
                        } else orchestrator.handleClick(
                                targetName, elementId, desc, isToggle, x, y,
                                allowChromeMenuForSettings = autonomousTaskGoal.contains("chrome", ignoreCase = true) &&
                                    autonomousTaskGoal.contains("settings", ignoreCase = true),
                                forbidAddingInstagramLike = isInstagramBulkTask(),
                                taskGoal = autonomousTaskGoal
                            )
                        result.put("success", actionRes.success)
                        result.put("message", actionRes.message)
                        actionRes.verified?.let { result.put("verified", it) }
                        if (actionRes.currentStateSummary.isNotBlank()) {
                            result.put("current_screen_elements", actionRes.currentStateSummary)
                        }
                        val instagramBatchEnd = isInstagramBulkTask() && actionRes.verified == true && actionRes.message.contains("stable end", true)
                        if (instagramBatchEnd) {
                            bulkEndOfListVerified = true
                            com.jarvis.assistant.automation.agent.AgentTaskEngine.current()?.let { task ->
                                bulkEndOfListVerified = task.completionEvidence == com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.END_REACHED &&
                                    task.processedItemSignatures.isNotEmpty()
                            }
                        }
                        if (!instagramBatchEnd && isAutonomousTaskRunning && com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(autonomousTaskGoal).isBulkAction && actionRes.success) {
                            // Any successful item mutation invalidates a previous end-of-list observation.
                            bulkEndOfListVerified = false
                            bulkNoProgressScrollCount = 0
                            lastBulkScreenSignature = null
                        }
                        val clickTarget = targetName.lowercase(Locale.ROOT)
                        val isGenerateAction = clickTarget.contains("generate") || clickTarget.contains("start generation") ||
                            clickTarget.contains("submit") || clickTarget.contains("create arrow")
                        if (isGoogleFlowCreationTask && flowPromptVerified && isGenerateAction && actionRes.success) {
                            val summaryText = actionRes.currentStateSummary.lowercase(Locale.ROOT)
                            val promptMarker = lastVerifiedFlowPrompt.trim().lowercase(Locale.ROOT).take(20)
                            val promptVisibleInProject = promptMarker.length >= 8 && summaryText.contains(promptMarker)
                            val generatedProjectVisible = listOf("created oct", "generating", "generation in progress", "video generated")
                                .any(summaryText::contains)
                            flowGenerationVerified = promptVisibleInProject && generatedProjectVisible
                            Log.i("JarvisService", "Flow submit verification: prompt=$flowPromptVerified, generation=$flowGenerationVerified, tapVerified=${actionRes.verified}")
                        }
                        if (actionRes.requiresUserConfirmation) {
                            result.put("requires_confirmation", true)
                            autonomousWaitingForUser = true
                            com.jarvis.assistant.automation.agent.AgentTaskEngine.setState(
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.BLOCKED
                            )
                        }
                    }

                    "type_text" -> {
                        val text = args.optString("text", "")
                        val targetInput = args.optString("target_input_name", "")
                        val submit = args.optBoolean("submit", false)
                        val x = if (args.has("x")) args.optInt("x") else null
                        val y = if (args.has("y")) args.optInt("y") else null
                        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                        val actionRes = orchestrator.handleType(text, targetInput.takeIf { it.isNotBlank() }, submit, x, y)
                        result.put("success", actionRes.success)
                        result.put("message", actionRes.message)
                        actionRes.verified?.let { result.put("verified", it) }
                        if (actionRes.currentStateSummary.isNotBlank()) {
                            result.put("current_screen_elements", actionRes.currentStateSummary)
                        }
                        val isPromptTarget = targetInput.contains("prompt", ignoreCase = true) ||
                            targetInput.contains("create", ignoreCase = true) || targetInput.contains("describe", ignoreCase = true)
                        if (isGoogleFlowCreationTask && isPromptTarget && actionRes.success && actionRes.verified == true) {
                            flowPromptVerified = true
                            lastVerifiedFlowPrompt = text
                            flowGenerationVerified = false
                            Log.i("JarvisService", "Google Flow prompt readback verified (${text.length} chars)")
                        }
                    }

                    "scroll_screen" -> {
                        val dir = args.optString("direction", "down")
                        val dist = args.optString("distance", "small")
                        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                        val activeRootForBatch = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance?.getActiveRootNode()
                        val hasExplicitInstagramUnlike = activeRootForBatch?.packageName?.toString()?.contains("instagram", true) == true &&
                            com.jarvis.assistant.vision.UiGroundingEngine().scanScreen(activeRootForBatch).any {
                                it.isClickable && it.primaryLabel.trim().startsWith("Unlike", true)
                            }
                        val actionRes = if (isInstagramBulkTask() && hasExplicitInstagramUnlike) {
                            orchestrator.runInstagramBulkUnlike(autonomousTaskGoal)
                        } else orchestrator.handleScroll(dir, dist)
                        result.put("success", actionRes.success)
                        result.put("message", actionRes.message)
                        actionRes.verified?.let { result.put("verified", it) }
                        if (actionRes.currentStateSummary.isNotBlank()) {
                            result.put("current_screen_elements", actionRes.currentStateSummary)
                        }
                        val instagramBatchEnd = isInstagramBulkTask() && actionRes.verified == true && actionRes.message.contains("stable end", true)
                        if (instagramBatchEnd) {
                            val task = com.jarvis.assistant.automation.agent.AgentTaskEngine.current()
                            bulkEndOfListVerified = task?.completionEvidence == com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.END_REACHED &&
                                (task.processedItemSignatures.isNotEmpty())
                        }
                        if (!instagramBatchEnd && isAutonomousTaskRunning && com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(autonomousTaskGoal).isBulkAction) {
                            val activeRoot = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance?.getActiveRootNode()
                            val signature = com.jarvis.assistant.automation.agent.ScreenSignatureCalculator.computeSignature(activeRoot)
                            val hasUsableObservation = signature.packageName.isNotBlank() && signature.elementCount > 0
                            if (hasUsableObservation && lastBulkScreenSignature?.isEquivalentTo(signature) == true) {
                                bulkNoProgressScrollCount++
                            } else {
                                bulkNoProgressScrollCount = 0
                            }
                            lastBulkScreenSignature = signature.takeIf { hasUsableObservation }
                            bulkEndOfListVerified = bulkNoProgressScrollCount >= 2
                            if (bulkEndOfListVerified) {
                                result.put("success", true)
                                result.put("bulk_end_of_list_verified", true)
                                result.put("message", "Two consecutive fresh screen observations after scrolling showed no further list content. Recheck that the visible batch is processed, then the requested list is at its end.")
                            }
                        }
                    }

                    "press_key" -> {
                        val key = args.optString("key", "back")
                        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                        val actionRes = orchestrator.handleKey(key)
                        result.put("success", actionRes.success)
                        result.put("message", actionRes.message)
                    }

                    "task_completed" -> {
                        val summary = args.optString("summary", "Task completed.")
                        if (!isAutonomousTaskRunning &&
                            (!lastCompletedTaskSummary.isNullOrBlank() || System.currentTimeMillis() - lastVerifiedCompletionAt < 15_000L)
                        ) {
                            Log.i("JarvisService", "Ignored a duplicate task_completed call after verified task completion")
                            result.put("success", true)
                            result.put("already_completed", true)
                            result.put("message", "This task was already completed and verified. Do not repeat the result.")
                            result.put("system_directive", "DUPLICATE COMPLETION: You already gave the final result. Remain silent and wait for the user.")
                        } else {
                        val goalObj = com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(autonomousTaskGoal)
                        val localCompletionCheck = verifyTaskCompletionLocally(autonomousTaskGoal)
                        if (isGoogleFlowCreationTask && (!flowPromptVerified || !flowGenerationVerified)) {
                            Log.w("JarvisService", "Rejected Google Flow completion without verified prompt and submission (prompt=$flowPromptVerified, generation=$flowGenerationVerified)")
                            result.put("success", false)
                            result.put("message", "Google Flow task is not verified complete. Confirm the prompt text is visible and a generated or processing video item is visible before reporting completion.")
                            result.put("system_directive", "COMPLETION REJECTED: Do not tell the user the video was submitted. Inspect the current Flow screen. If the prompt is missing, enter it and verify it; if Generate has not started, click the visible Generate button and wait for a processing or generated item. Report a blocker honestly if the screen cannot confirm it.")
                        } else if (isAutonomousTaskRunning && goalObj.isBulkAction && !bulkEndOfListVerified) {
                            Log.w("JarvisService", "Premature task_completed rejected for bulk action goal: '$autonomousTaskGoal'")
                            result.put("success", false)
                            result.put("message", "Bulk task completion rejected: no end-of-list evidence yet. Continue processing matching visible items, then scroll and re-observe until two consecutive screen signatures show no further list content.")
                            result.put("system_directive", "COMPLETION REJECTED: The request explicitly applies to ALL matching items. Do not claim completion. Inspect the fresh screen, process each visible matching target once, then scroll and observe again. Repeat until the app shows no further content; do not scroll past a visible target before processing it.")
                        } else if (!isAutonomousTaskRunning || !localCompletionCheck.first) {
                            com.jarvis.assistant.automation.agent.AgentTaskEngine.recordCompletionEvidence(
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.UNKNOWN,
                                if (isAutonomousTaskRunning) localCompletionCheck.second else "There is no active autonomous task to complete"
                            )
                            result.put("success", false)
                            result.put("message", "Completion is unverified: ${if (isAutonomousTaskRunning) localCompletionCheck.second else "There is no active autonomous task to complete"}")
                            result.put("system_directive", "COMPLETION REJECTED: Do not claim the task is done. The app has not verified the requested final state. Re-observe, continue only with a clear safe action, or report the blocker honestly.")
                        } else {
                            com.jarvis.assistant.automation.agent.AgentTaskEngine.recordCompletionEvidence(
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.VERIFIED_GOAL,
                                localCompletionCheck.second
                            )
                            Log.i("JarvisService", "task_completed received: Autonomous task marked COMPLETE.")
                            lastVerifiedCompletionAt = System.currentTimeMillis()
                            isAutonomousTaskRunning = false
                            val engineCompleted = com.jarvis.assistant.automation.agent.AgentTaskEngine.finish(
                                com.jarvis.assistant.automation.agent.AgentTaskEngine.State.COMPLETED
                            )
                            autonomousStepCount = 0
                            bulkEndOfListVerified = false
                            bulkNoProgressScrollCount = 0
                            lastBulkScreenSignature = null
                            isGoogleFlowCreationTask = false
                            flowPromptVerified = false
                            flowGenerationVerified = false
                            lastVerifiedFlowPrompt = ""
                            autonomousLoopJob?.cancel()
                            autonomousLoopJob = null
                            result.put("success", engineCompleted)
                            result.put("message", if (engineCompleted) "Task completed and locally verified: $summary" else "Task completion was rejected because local verification did not pass.")
                            lastCompletedTaskSummary = summary
                            if (preferences.isSilentExecutionMode) {
                                result.put("system_directive", "SILENT EXECUTION: Do NOT speak or play audio. Task completed silently.")
                            } else {
                                val alreadySpoke = synchronized(currentTurnAssistantText) {
                                    currentTurnAssistantText.isNotBlank()
                                }
                                if (alreadySpoke) {
                                    result.put("system_directive", "TASK RECORDED: You already confirmed completion aloud to the user. Do NOT repeat yourself. Remain completely silent.")
                                } else {
                                    result.put("system_directive", "TASK COMPLETED: Speak ONE short confirmation sentence to the user in your natural voice: '$summary'. Do NOT repeat if already spoken.")
                                }
                                if (!alreadySpoke && liveWebSocket?.isSessionReady() != true && audioPlayer?.isPlaying() != true) {
                                    // Offline fallback: speak via TTS only when Gemini Live is offline
                                    lastCompletedTaskSummary = null
                                    tts?.speak(com.jarvis.assistant.ultron.UltronPersonality.spoken(summary), TextToSpeech.QUEUE_FLUSH, null, "task_done")
                                }
                            }
                        }
                        }
                    }

                    "inspect_screen" -> {
                        val orchestrator = com.jarvis.assistant.vision.VisualTaskOrchestrator.getInstance()
                        val summary = orchestrator.inspectScreen(waitForContent = true)
                        result.put("success", true)
                        result.put("screen_summary", summary)
                        result.put("message", "Screen inspected successfully.")
                    }


                    "qox_open_terminal" -> {
                        val opened = com.jarvis.assistant.pro.QuantProAccess.allowsTool(applicationContext, name) &&
                            !isAutonomousTaskRunning &&
                            com.jarvis.assistant.pro.QuantOpenIntent.openFromSpeech(applicationContext,requestTranscript)
                        result.put("success",opened)
                        result.put("message",if(opened) "Sovereign Terminal opened." else "Explicit foreground voice request required; say Open Trading Terminal.")
                    }
                    else -> {
                        val handledByFeatures = com.jarvis.assistant.automation.features.FeatureTools.execute(
                            applicationContext, name, args, result
                        )
                        if (!handledByFeatures) {
                            Log.w("JarvisService", "Unknown toolCall name: $name")
                            result.put("success", false)
                            result.put("message", "Unknown tool: $name")
                        }
                    }
                }

                if (isAutomationTool && name != "task_completed") {
                    val toolSuccess = result.optBoolean("success", true)
                    com.jarvis.assistant.automation.agent.AgentTaskEngine.recordVerifiedStep(
                        name,
                        result.optString("message", "Tool action completed"),
                        result.optBoolean("verified", false)
                    )
                    if (!toolSuccess) {
                        com.jarvis.assistant.automation.agent.AgentTaskEngine.failCurrentStep(
                            result.optString("message", "Tool action failed"),
                            blocked = result.optBoolean("requires_confirmation", false)
                        )
                    }
                    // Notification codes must never be forwarded to a remote planner.
                    val goalObj = com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(autonomousTaskGoal)
                    val bulkNotice = if (goalObj.isBulkAction) " [PERSISTENT BULK ACTION MODE: Goal involves '${goalObj.bulkKeywords.joinToString()}'. Process ALL matching items by scrolling down iteratively! Do NOT declare completion after only one screen.]" else ""
                    result.put("step_number", autonomousStepCount)
                    result.put("autonomous_goal", autonomousTaskGoal)
                    if (toolSuccess) consecutiveToolFailures = 0 else consecutiveToolFailures++
                    val toolSig = name + ":" + normalizedArgsSignature(args)
                    if (name != "scroll_screen" && toolSig == lastToolSignature) sameToolRepeatCount++
                    else { lastToolSignature = toolSig; sameToolRepeatCount = 1 }
                    if (consecutiveToolFailures >= MAX_CONSECUTIVE_FAILURES ||
                        (sameToolRepeatCount >= 3 && !isInstagramBulkTask()) ||
                        autonomousStepCount >= autonomousTaskStepLimit()) {
                        autonomousHardStop = true
                    }
                    if (autonomousHardStop) {
                        com.jarvis.assistant.automation.agent.AgentTaskEngine.finish(
                            com.jarvis.assistant.automation.agent.AgentTaskEngine.State.FAILED,
                            "Autonomous safety limit reached after repeated failures or actions."
                        )
                        result.put("autonomous_status", "STOPPED")
                        result.put("system_directive", "HARD STOP: you are repeating actions or failing repeatedly. Do NOT call any more tools. Tell the user honestly, in one or two short sentences, what you actually completed and what went wrong (do NOT claim success), then wait for their next instruction.")
                    } else if (toolSuccess) {
                        result.put("autonomous_status", "EXECUTED")
                        result.put("system_directive", "AUTONOMOUS STEP $autonomousStepCount EXECUTED. OVERARCHING GOAL: '$autonomousTaskGoal'$bulkNotice. MANDATE: Inspect the screen. If the OVERARCHING GOAL is not yet 100% finished on screen, you MUST IMMEDIATELY take the next concrete action (click, type, scroll, wait for install/open). NEVER ABANDON THE TASK MID-WAY! NEVER call task_completed until the ultimate goal is fully achieved on screen!")
                    } else {
                        result.put("autonomous_status", "FAILED")
                        val failMsg = result.optString("message", "Action failed")
                        result.put("system_directive", "CRITICAL WARNING: STEP $autonomousStepCount FAILED ($failMsg). You MUST NOT claim the action succeeded, do NOT say you completed it, and do NOT call task_completed! Inspect the current screen first. Do not repeat a possibly completed action. Stop if the target is ambiguous or requires a secret.")
                    }
                }

                            if (!result.optBoolean("requires_confirmation", false)) {
                                Evolution.tool(app, name, result.optBoolean("success", !result.has("error")))
                            }
                            originatingSocket.sendToolResponse(callId, name, result)
                        }
                    } catch (e: TimeoutCancellationException) {
                        Log.e("JarvisService", "Tool call '$name' (callId=$callId) timed out. Verify completed steps before retrying.")
                        val timeoutResult = JSONObject().apply {
                            put("success", false)
                            put("message", "Tool execution timed out. Verify completed steps before retrying.")
                        }
                        Evolution.record(applicationContext, Area.tool(name), Outcome.TIMEOUT)
                        originatingSocket.sendToolResponse(callId, name, timeoutResult)
                    } catch (e: CancellationException) {
                        Log.i("JarvisService", "Tool call '$name' (callId=$callId) was cancelled.")
                        throw e
                    } catch (e: Exception) {
                        Log.e("JarvisService", "Tool call '$name' execution failed: ${e.message}", e)
                        val errResult = JSONObject().apply {
                            put("success", false)
                            put("message", "Error: ${e.message}")
                        }
                        Evolution.tool(applicationContext, name, false)
                        originatingSocket.sendToolResponse(callId, name, errResult)
                    } finally {
                        isExecutingTool = false
                    }
                }
            } finally {
                if (thisJob != null) activeToolJobs.remove(thisJob)
            }
        }
        activeToolJob = job
    }



    private suspend fun verifyTaskCompletionLocally(goal: String): Pair<Boolean, String> {
        if (isGoogleFlowCreationTask) {
            return (flowPromptVerified && flowGenerationVerified) to
                if (flowPromptVerified && flowGenerationVerified) "Flow prompt and generated/processing item were verified" else "Flow output evidence is incomplete"
        }

        val service = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
            ?: return false to "Accessibility service is unavailable"
        val root = service.getActiveRootNode()
            ?: return false to "The active application screen is unavailable"
        val packageName = root.packageName?.toString().orEmpty().lowercase(Locale.ROOT)
        val elements = com.jarvis.assistant.vision.UiGroundingEngine().scanScreen(root)
        val signature = com.jarvis.assistant.automation.agent.ScreenSignatureCalculator.computeSignature(root)
        val summary = com.jarvis.assistant.vision.UiGroundingEngine().formatElementsSummary(elements, root)
        com.jarvis.assistant.automation.agent.AgentTaskEngine.observe(signature, packageName, summary)

        if (com.jarvis.assistant.automation.agent.AgentTaskEngine.isCancelled()) {
            return false to "The task was cancelled"
        }
        val normalizedGoal = com.jarvis.assistant.automation.agent.AgentTaskEngine.normalize(goal)
        val goalModel = com.jarvis.assistant.automation.agent.TaskGoal.fromUserUtterance(goal)
        if (goalModel.isBulkAction) {
            val task = com.jarvis.assistant.automation.agent.AgentTaskEngine.current()
            val endObserved = task?.completionEvidence == com.jarvis.assistant.automation.agent.AgentTaskEngine.CompletionEvidence.END_REACHED
            val processed = task?.processedItemSignatures?.size ?: 0
            return (endObserved && processed > 0) to
                if (endObserved && processed > 0) "Reached list end after verifying $processed unique items" else "Bulk completion lacks verified per-item outcomes and end-of-list evidence (tracked items: $processed)"
        }

        val expectedPackage = expectedPackageForTask(goal)?.lowercase(Locale.ROOT)
        if (expectedPackage != null && !packageName.contains(expectedPackage)) {
            return false to "Foreground app is '$packageName'; expected an app matching '$expectedPackage'"
        }

        val openIntent = listOf("open", "launch", "start", "kholo", "khol do", "app kholo")
            .any(normalizedGoal::contains)
        val expectedAppWords = when {
            expectedPackage == "spotify" -> setOf("spotify")
            expectedPackage == "instagram" -> setOf("instagram", "insta")
            expectedPackage == "chrome" -> setOf("chrome", "browser", "google")
            expectedPackage == "com.google.android.gm" -> setOf("gmail", "email")
            else -> setOf(expectedPackage.orEmpty().substringAfterLast('.'))
        }
        val openTargetTerms = normalizedGoal.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }
            .filterNot { it in expectedAppWords || it in setOf("jarvis", "please", "open", "launch", "start", "app", "the", "khol", "kholo", "do") }
        if (expectedPackage != null && openIntent) {
            if (openTargetTerms.isEmpty()) return true to "Expected application is foreground: $packageName"
            val destinationMatched = elements.any { item ->
                !item.isEditable && item.hasTextOrDesc &&
                    openTargetTerms.all { item.primaryLabel.lowercase(Locale.ROOT).contains(it) }
            }
            if (destinationMatched) return true to "Expected app is foreground and requested destination is visible"
        }

        val targetTerms = normalizedGoal.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }
            .filterNot { it in setOf("jarvis", "please", "open", "launch", "start", "spotify", "youtube", "instagram", "playlist", "meri", "mera", "par", "mein", "find", "search", "look", "song", "track", "play", "karo", "kar", "do", "dhundo", "dhoondh", "liked", "reels", "posts", "unlike", "all", "every", "the", "for", "and", "with", "aur", "ko", "pe", "se", "ke", "ki", "ka", "bajao", "wale", "wali") }
        val matchingVisibleItems = elements.filter { item ->
            !item.isEditable && item.hasTextOrDesc && targetTerms.isNotEmpty() &&
                targetTerms.all { term -> item.primaryLabel.lowercase(Locale.ROOT).contains(term) }
        }

        val playbackRequested = listOf("play", "play karo", "play it", "bajao").any(normalizedGoal::contains)
        if (playbackRequested) {
            val spotifyOrYoutube = packageName.contains("spotify") || packageName.contains("youtube")
            if (!spotifyOrYoutube || matchingVisibleItems.size != 1) {
                return false to "Could not uniquely match the requested track in the active player"
            }
            val playbackEvidence = elements.any { item ->
                val label = item.primaryLabel.lowercase(Locale.ROOT)
                label.contains("pause") || label.contains("now playing") || label.contains("currently playing")
            }
            return playbackEvidence to if (playbackEvidence) "Unique requested track is visible and player exposes a pause/playing state" else "Requested track is visible, but active playback is not confirmed"
        }

        val searchRequested = listOf("search", "find", "look for", "dhundo", "dhoondh", "talaash").any(normalizedGoal::contains)
        if (searchRequested && matchingVisibleItems.size == 1) {
            return true to "One visible, non-editable result matches the requested terms"
        }

        if (openIntent && expectedPackage != null) {
            return false to "The app is foreground, but the requested destination is not verified"
        }
        return false to "No local verifier is available for this goal type"
    }

    private suspend fun executeSerializedTaskMutation(name: String, operation: suspend () -> Boolean): Boolean =
        com.jarvis.assistant.automation.agent.AgentTaskEngine.executeUiMutation(name, operation)

    private fun isFlowCreationIntent(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        val mentionsCreation = listOf("create", "make", "generate", "video", "prompt", "submit", "film").any(lower::contains)
        return mentionsCreation
    }

    private suspend fun waitForWebDestination(
        orchestrator: com.jarvis.assistant.vision.VisualTaskOrchestrator,
        expectedUrl: String
    ): Pair<Boolean, String> {
        val expectedHost = Uri.parse(expectedUrl).host?.lowercase(Locale.ROOT).orEmpty()
        val isFlow = expectedHost.contains("flow.google") || expectedUrl.contains("flow.google", ignoreCase = true)
        var latestSummary = ""
        repeat(12) {
            delay(300)
            val service = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
            val root = service?.getActiveRootNode()
            val packageName = root?.packageName?.toString().orEmpty()
            if (packageName.contains("chrome", ignoreCase = true) || packageName.contains("browser", ignoreCase = true)) {
                latestSummary = orchestrator.inspectScreen(waitForContent = true)
                val summary = latestSummary.lowercase(Locale.ROOT)
                val pageVisible = if (isFlow) {
                    listOf("what do you want to create", "start creating or drop media", "long live the process", "google flow can make mistakes", "new project")
                        .any(summary::contains)
                } else {
                    expectedHost.isBlank() || summary.contains(expectedHost) || summary.contains("${expectedHost.substringBefore('.')}")
                }
                if (pageVisible) return true to latestSummary
            }
        }
        return false to latestSummary
    }

    private fun isStopCommand(text: String): Boolean {
        val clean = text.lowercase(Locale.ROOT).trim().trimEnd('.', '!', '?')
        if (clean in setOf("ఆపు", "ఆగు", "ఆపేయ్", "పని ఆపు", "ఒక్క నిమిషం", "జార్విస్ ఆపు", "జార్విస్ ఆగు", "ఆపెయ్", "ఆగండి", "aapu", "aagu", "jarvis aapu", "jarvis aagu")) return true
        val patterns = listOf(
            "stop", "ruk jao", "ruko", "cancel", "abort", "pause",
            "bas karo", "thahar", "hold on", "ruk ja", "band karo"
        )
        val matched = patterns.firstOrNull { containsPhrase(clean, it) } ?: return false
        val matchIndex = clean.indexOf(matched)
        val precedingWords = clean.take(matchIndex).trim().split(Regex("\\s+")).takeLast(3)
        if (precedingWords.any { it in setOf("not", "dont", "don't", "never", "without", "mat", "nahi") }) {
            return false
        }
        return true
    }

    /**
     * Processes all queued tool calls after speaker verification completes.
     * If [verified] is true, each queued tool call is executed via handleToolCallExecution.
     * If [verified] is false, each queued tool call gets an "access denied" error response.
     */
    private fun processPendingToolCalls(turnId: Long, verified: Boolean) {
        if (!voiceTurnGate.isCurrent(turnId)) return
        for (tc in pendingToolCalls.toList()) {
            if (tc.turnId != turnId || !pendingToolCalls.remove(tc)) continue
            if (!voiceTurnGate.isCurrent(turnId) || liveWebSocket !== tc.socket) continue
            if (verified && voiceTurnGate.authorized(turnId, ownerCheckRequired())) {
                // Same-turn transcript may have completed while biometric work was pending.
                handleToolCallExecution(tc.copy(transcript = userTranscriptSnapshot()))
            } else if (!verified && !voiceTurnGate.authorized(turnId, ownerCheckRequired())) {
                tc.socket.sendToolResponse(tc.callId, tc.name, JSONObject().put("error", "Access denied: Voice does not match owner."))
            }
        }
    }

    private fun checkAndExecuteCommand(userSpeech: String, deviceOnly: Boolean, turnId: Long) {
        if (!voiceTurnGate.authorized(turnId, ownerCheckRequired())) return
        val cleanSpeech = userSpeech.trim()
        if (cleanSpeech.isBlank()) return

        if (cleanSpeech.lowercase(Locale.ROOT).matches(Regex(".*\\b(stop|cancel task|cancel automation|bas karo|ruk jao)\\b.*"))) {
            com.jarvis.assistant.automation.agent.AgentTaskEngine.requestCancellation()
            autonomousLoopJob?.cancel()
            activeToolJobs.forEach { it.cancel() }
            activeToolJob?.cancel()
            isAutonomousTaskRunning = false
            lastHandledCommandText = cleanSpeech
            announce("Okay, I stopped the current task.")
            return
        }
        if (hasExecutedCommandInCurrentTurn) return

        if (preferences.isOwnerVoiceEnabled && preferences.hasOwnerVoiceProfile() && !isCurrentTurnOwnerVoiceVerified) {
            Log.w("JarvisService", "BLOCKED local command execution: Speaker is not verified owner! ('$cleanSpeech')")
            return
        }

        Log.d("JarvisService", "checkAndExecuteCommand: '$cleanSpeech'")

        val app = application as? JarvisApp ?: return
        val isAwaitingConfirm = app.whatsAppAssistant.hasPendingDraft() || pendingGenericCommand != null
        val isAwaitingDisambig = app.whatsAppAssistant.isAwaitingDisambiguation()

        val parsed = CommandParser.parse(
            input = cleanSpeech,
            isAwaitingConfirmation = isAwaitingConfirm,
            isAwaitingDisambiguation = isAwaitingDisambig
        )

        val cmd = parsed.command
        if (cleanSpeech == lastHandledCommandText && !CommandParser.repeatableStep(parsed)) return
        if (deviceOnly && !CommandParser.isExplicitDeviceControl(parsed)) return

        // A generic pending confirmation (e.g. an unclear "play X" request) takes
        // priority over a WhatsApp draft confirmation if somehow both are pending.
        if (cmd is com.jarvis.assistant.automation.command.JarvisCommand.ConfirmAction && pendingGenericCommand != null) {
            lastHandledCommandText = cleanSpeech
            val genericCmd = pendingGenericCommand
            pendingGenericCommand = null
            if (cmd.confirmed && genericCmd != null) {
                Log.i("JarvisService", "User confirmed pending command: $genericCmd")
                executeDetectedCommand(genericCmd, cleanSpeech, turnId)
            } else {
                Log.i("JarvisService", "User cancelled pending command: $genericCmd")
                announce("Okay, I won't do that.")
            }
            return
        }

        if (cmd != null && parsed.confidence >= 0.90f) {
            // If the requested video/song is too vague or could easily be a mis-hearing
            // (e.g. Jarvis only caught one short/filler word), confirm with the user
            // instead of guessing and playing the wrong thing.
            if (cmd is com.jarvis.assistant.automation.command.JarvisCommand.PlayYouTube &&
                com.jarvis.assistant.automation.command.CommandParser.isAmbiguousPlayQuery(cmd.query)
            ) {
                lastHandledCommandText = cleanSpeech
                pendingGenericCommand = cmd
                Log.i("JarvisService", "Ambiguous YouTube query '${cmd.query}', asking for confirmation before playing")
                announce("Did you want me to play \"${cmd.query}\" on YouTube? Say yes to confirm, or tell me the name again.")
                return
            }

            lastHandledCommandText = cleanSpeech
            Log.i("JarvisService", "USER TEXT → Detected command [${parsed.matchedPattern}] confidence=${parsed.confidence}: $cmd")
            executeDetectedCommand(cmd, cleanSpeech, turnId)
        } else {
            Log.d("JarvisService", "No command match from user text (confidence=${parsed.confidence})")
        }
    }

    /**
     * Speaks a short message locally via TTS and also surfaces it in the chat/event UI,
     * used for quick confirmations/cancellations that don't need a full Gemini round-trip.
     */
    private fun announce(message: String) {
        serviceScope.launch { _events.emit(message) }
    }

    private data class TurnCommandResult(
        val message: String, val success: Boolean = false, val verified: Boolean = false,
        val dispatched: Boolean = false, val duplicate: Boolean = false
    )

    /** Claim on the execution dispatcher, after queued work and before the device mutation. */
    private suspend fun executeTurnCommand(
        app: JarvisApp, command: JarvisCommand, turnId: Long, deduplicate: Boolean,
        transportCurrent: () -> Boolean = { true }
    ): TurnCommandResult = withContext(Dispatchers.Main.immediate) {
        if (!transportCurrent()) return@withContext TurnCommandResult("Stale tool request. No action taken.")
        val key = if (deduplicate) DeviceControlRouter.actionKey(command) else null
        when (voiceTurnGate.claimAction(turnId, ownerCheckRequired(), key)) {
            VoiceTurnGate.ActionClaim.DUPLICATE ->
                TurnCommandResult("Already requested this turn. Do not repeat.", duplicate = true)
            VoiceTurnGate.ActionClaim.UNAUTHORIZED ->
                TurnCommandResult("Turn expired or not authorized. No action taken.")
            VoiceTurnGate.ActionClaim.CAPACITY ->
                TurnCommandResult("Too many distinct actions in this turn. No action taken.")
            VoiceTurnGate.ActionClaim.CLAIMED -> {
                val message = app.commandExecutor.executeWhenCurrent(command) {
                    transportCurrent() && voiceTurnGate.authorized(turnId, ownerCheckRequired())
                }
                TurnCommandResult(message, CommandParser.controlSucceeded(message),
                    CommandParser.controlVerified(message), dispatched = true)
            }
        }
    }

    private fun executeDetectedCommand(command: com.jarvis.assistant.automation.command.JarvisCommand, source: String, turnId: Long) {
        if (!voiceTurnGate.authorized(turnId, ownerCheckRequired())) return
        if (command is com.jarvis.assistant.automation.command.JarvisCommand.GoToBackground) {
            minimizeToHomeScreen()
            enterStandby(announce = false)
            return
        }
        hasExecutedCommandInCurrentTurn = true
        suppressAudioUntilTurnComplete = false
        if (command is com.jarvis.assistant.automation.command.JarvisCommand.PlayYouTube) {
            audioPlayer?.flush()
        }
        val app = application as? JarvisApp ?: return

        serviceScope.launch {
            try {
                if (!voiceTurnGate.authorized(turnId, ownerCheckRequired())) return@launch
                val raw = if (DeviceControlRouter.actionKey(command) != null) {
                    val action = executeTurnCommand(app, command, turnId, true)
                    if (!action.dispatched) return@launch
                    Evolution.record(app, Area.DEVICE, if (action.success) Outcome.OK else Outcome.ERROR)
                    action.message
                } else app.commandExecutor.execute(command)
                val result = com.jarvis.assistant.ultron.UltronPersonality.spoken(raw)
                if (DeviceControlRouter.actionKey(command) != null) _events.emit(result)
                Log.i("JarvisService", "Local command result: $result")
                app.memoryManager.addShortTermTurn(source, result)
            } catch (e: Exception) {
                Log.e("JarvisService", "Command execution FAILED: ${e.message}", e)
            }
        }
    }

    private fun finalizeTurn() {
        val rawReply = currentTurnAssistantText.toString().trim()
        val reply = com.jarvis.assistant.ultron.UltronPersonality.spoken(rawReply.replace(Regex("\\s+"), " "))
        val rawQuery = userTranscriptSnapshot().trim()
        val query = rawQuery.replace(Regex("\\s+"), " ")
        val app = application as? JarvisApp

        val isOwnerCheckPassed = !ownerCheckRequired() || isCurrentTurnOwnerVoiceVerified
        if (query.isNotEmpty() && isOwnerCheckPassed) {
            app?.memoryManager?.learnPreferencesFromConversation(query)
        }

        if (reply.isNotEmpty() && app != null) {
            if (isOwnerCheckPassed) {
                app.chatRepository.addTurn(
                    userText = query.ifEmpty { "Spoken user query" },
                    jarvisText = reply
                )
                app.memoryManager.addShortTermTurn(
                    userText = query.ifEmpty { "Spoken user query" },
                    jarvisText = reply
                )
            }
        }
        currentTurnAssistantText.clear()
        synchronized(currentTurnUserText) { currentTurnUserText.clear() }
        _liveUserTranscript.value = ""
        _liveAssistantResponse.value = ""
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false
        consecutiveVoicedFrames = 0
        totalVoicedFramesInCurrentUtterance = 0
        hasExecutedCommandInCurrentTurn = false
        lastHandledCommandText = ""
        // Seal verification; retain the identity for already accepted actions and an
        // authorized autonomous continuation until actual new input opens a turn.
        val finishedTurn = voiceTurnGate.current()
        voiceTurnGate.seal(finishedTurn)
        pendingToolCalls.removeIf { it.turnId == finishedTurn }
        synchronized(currentUtteranceAudioStream) { currentUtteranceAudioStream.reset() }
    }

    private fun stopActiveConversation() {
        audioConversationGeneration.incrementAndGet()
        synchronized(voiceTurnGate) {
            voiceTurnGate.clearLease()
            beginOwnerTurn(inheritLease = false)
        }
        startupAudioBuffer?.close()
        startupAudioBuffer = null
        inactivityJob?.cancel()
        inactivityJob = null
        liveSetupJob?.cancel()
        liveSetupJob = null
        thinkingTimeoutJob?.cancel()
        thinkingTimeoutJob = null
        voiceTurnGate.cancelFinalization()
        cancelAllActiveTools()
        com.jarvis.assistant.automation.agent.AgentTaskEngine.resetForSession()
        _isSessionOn.value = false
        speakerBargeInPending = false
        speakerBargeInCapture = false
        modelOutputInProgress = false
        finalizeTurn()


        currentTurnAssistantText.clear()
        synchronized(currentTurnUserText) { currentTurnUserText.clear() }
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false

        audioRecorder?.stop()
        audioRecorder = null
        headsetOnset.clear()
        synchronized(preSpeechRingBuffer) { preSpeechRingBuffer.clear() }

        audioPlayer?.flush()
        audioPlayer?.release()
        audioPlayer = null

        liveWebSocket?.disconnect()
        liveWebSocket = null

        setConversationState(ConversationState.IDLE)
        _connectionStatus.value = "READY"
        _audioLevel.value = 0f
        headsetAudioRouter?.stop()
    }

    private fun startInactivityTimer() {
        inactivityJob?.cancel()
        inactivityJob = serviceScope.launch {
            while (isActive && _isSessionOn.value) {
                delay(15_000)
                if (System.currentTimeMillis() - lastUserSpeechDetectedTime >= INACTIVITY_TIMEOUT_MS) {
                    enterStandby(announce = false)
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // Standby / wake-word listening (local Ultron model with speech fallback)
    // ---------------------------------------------------------------------

    private fun enterStandby(announce: Boolean = false) {
        if (_isStandby.value) return
        abandonAudioDuckFocus()
        com.jarvis.assistant.audio.JarvisSoundEffects.playStandbySound()
        isPendingBackgroundTransition = false
        stopActiveConversation()
        currentTurnAssistantText.clear()
        synchronized(currentTurnUserText) { currentTurnUserText.clear() }
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false
        _isStandby.value = true
        standbyActivatedTime = System.currentTimeMillis()
        updateNotification()

        serviceScope.launch(Dispatchers.Main) {
            delay(500)
            if (_isStandby.value && voskSpeechService == null) {
                startWakeListening()
            }
            // Watchdog: if the microphone was taken by another app or the engine stopped,
            // quietly start listening again while still in standby.
            while (_isStandby.value) {
                delay(10_000)
                if (_isStandby.value && voskSpeechService == null && wakeReader?.isActive != true && !forceFinalizeBusy.get()) {
                    com.jarvis.assistant.audio.WakeDiagnostics.record("watchdog restarted wake listening")
                    startWakeListening()
                }
            }
        }
    }

    private fun exitStandbyListening() {
        _isStandby.value = false
        wakeReader?.cancel()
        wakeReader = null
        try {
            voskSpeechService?.stop()
            voskSpeechService?.shutdown()
        } catch (e: Exception) {
            Log.e("JarvisService", "Error stopping Vosk SpeechService: ${e.message}")
        }
        voskSpeechService = null
    }

    private fun startWakeListening() {
        if (!_isStandby.value) return
        if (voskSpeechService != null || wakeReader?.isActive == true) return
        if (!useSpeechFallback && getSharedPreferences("ultron_extras",0).getBoolean("onnx",false)) {
            wakeReader = serviceScope.launch(Dispatchers.IO) {
                var verified = false
                try {
                    val detected = com.jarvis.assistant.audio.UltronListener.listen(applicationContext) { pcm ->
                        if (isPhoneCallActive() || audioPlayer?.isPlaying() == true || tts?.isSpeaking == true || SystemClock.elapsedRealtime() - lastPlaybackEndTime < 400L) false
                        else if (!ownerCheckRequired()) true
                        else {
                            val owner = com.jarvis.assistant.audio.OwnerVoiceManager
                            val match = owner.extractSpeakerVector(pcm)?.let { owner.verifySpeakerVector(it, preferences) }
                            verified = match?.isMatch == true
                            // As with short Vosk utterances, an inconclusive score never grants an owner lease.
                            match == null || verified || match.distance <= match.threshold * 1.6f
                        }
                    }
                    if (detected) withContext(Dispatchers.Main) {
                        if (_isStandby.value && !isPhoneCallActive()) {
                            if (verified) voiceTurnGate.recordWakeMatch(SystemClock.elapsedRealtime())
                            com.jarvis.assistant.audio.WakeDiagnostics.countAccepted()
                            com.jarvis.assistant.audio.WakeDiagnostics.record("Ultron detected locally")
                            onWakeWordDetected()
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Throwable) {
                    if (e is VirtualMachineError) throw e
                    if (isActive && _isStandby.value) {
                        com.jarvis.assistant.audio.WakeDiagnostics.record("Wake retry: " + e.javaClass.simpleName)
                        useSpeechFallback = true
                    }
                }
            }
            return
        }

        val model = VoskModelManager.model
        if (model == null) {
            Log.i("JarvisService", "Vosk model still loading; triggering init and will start once ready")
            VoskModelManager.init(applicationContext, serviceScope)
            serviceScope.launch {
                VoskModelManager.isModelReady.collect { ready ->
                    if (ready && _isStandby.value && voskSpeechService == null) {
                        startWakeListening()
                    }
                }
            }
            return
        }

        try {
            standbyActivatedTime = System.currentTimeMillis()
            // Fallback for devices without working ONNX Runtime.
            val grammar = com.jarvis.assistant.ultron.UltronBrain.voskGrammar()
            val rec = Recognizer(model, 16000.0f, grammar)
            rec.setWords(true)
            val spkModel = VoskModelManager.speakerModel
            if (spkModel != null) {
                rec.setSpeakerModel(spkModel)
                Log.i("JarvisService", "Attached SpeakerModel to Vosk wake recognizer for owner voice gating")
            }
            val service = SpeechService(rec, 16000.0f)
            service.startListening(voskListener)
            voskSpeechService = service
            Log.i("JarvisService", "Vosk wake-word listening active (strict multi-syllable phrase grammar)")
        } catch (e: Exception) {
            Log.e("JarvisService", "Failed to start Vosk SpeechService: ${e.message}", e)
            try {
                voskSpeechService?.stop()
            } catch (_: Exception) {}
            voskSpeechService = null
            serviceScope.launch { _events.emit("Mic error: ${e.message}") }
        }
    }

    @Volatile private var partialWakeText = ""
    @Volatile private var partialWakeSinceMs = 0L
    private val forceFinalizeBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun handleVoskPartial(hypothesisJson: String?) {
        if (hypothesisJson.isNullOrBlank() || !_isStandby.value) return
        val rawPartial: String = try {
            JSONObject(hypothesisJson).optString("partial", "")
        } catch (e: Exception) {
            ""
        }
        val partial = rawPartial.trim().lowercase(Locale.ROOT)
        val hasWakeWord = com.jarvis.assistant.ultron.UltronBrain.containsWakeWord(partial)
        if (!hasWakeWord) {
            partialWakeText = ""
            partialWakeSinceMs = 0L
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (partial != partialWakeText) {
            partialWakeText = partial
            partialWakeSinceMs = now
            return
        }
        if (now - partialWakeSinceMs >= 400L && forceFinalizeBusy.compareAndSet(false, true)) {
            com.jarvis.assistant.audio.WakeDiagnostics.record("partial '$partial' stable - checking now")
            serviceScope.launch(Dispatchers.Default) { forceWakeFinalize() }
        }
    }

    /** Ends the current recognition early so its FINAL result (with confidence) is checked now. */
    private suspend fun forceWakeFinalize() {
        try {
            val svc = voskSpeechService
            if (svc != null && _isStandby.value) {
                try {
                    svc.stop() // posts onFinalResult -> checkVoskHypothesis
                } catch (e: Exception) {
                    Log.w("JarvisService", "forceWakeFinalize stop failed: ${e.message}")
                }
                delay(300)
            }
            if (_isStandby.value) {
                // Not woken (rejected or no match): release the old recognizer and listen again.
                withContext(Dispatchers.Main) {
                    try {
                        voskSpeechService?.shutdown()
                    } catch (e: Exception) {
                        Log.w("JarvisService", "forceWakeFinalize shutdown failed: ${e.message}")
                    }
                    voskSpeechService = null
                    startWakeListening()
                }
            }
        } finally {
            partialWakeText = ""
            partialWakeSinceMs = 0L
            forceFinalizeBusy.set(false)
        }
    }

    private val voskListener = object : VoskRecognitionListener {
        override fun onPartialResult(hypothesis: String?) {
            // Partials never wake ULTRON directly (they are unstable). They only trigger an early
            // FINAL check when the wake word has been stable for a moment, because in a noisy room
            // the engine may otherwise wait many seconds for a silence that never comes.
            handleVoskPartial(hypothesis)
        }

        override fun onResult(hypothesis: String?) {
            checkVoskHypothesis(hypothesis)
        }

        override fun onFinalResult(hypothesis: String?) {
            checkVoskHypothesis(hypothesis)
        }

        override fun onError(exception: Exception?) {
            Log.e("JarvisService", "Vosk error: ${exception?.message}")
            if (_isStandby.value) {
                serviceScope.launch(Dispatchers.Main) {
                    delay(1500)
                    if (_isStandby.value && voskSpeechService == null) {
                        startWakeListening()
                    }
                }
            }
        }

        override fun onTimeout() {
            if (_isStandby.value && voskSpeechService == null) {
                startWakeListening()
            }
        }
    }

    private fun checkVoskHypothesis(hypothesisJson: String?) {
        if (hypothesisJson.isNullOrBlank() || !_isStandby.value) return
        if (isPhoneCallActive()) return

        // 1. Standby cooldown: ignore microphone input for 800ms after entering standby
        // to prevent ambient chimes or trailing speech from falsely re-triggering wake.
        if (System.currentTimeMillis() - standbyActivatedTime < 800L) {
            Log.d("JarvisService", "Ignored hypothesis during standby cooldown")
            return
        }

        try {
            val json = JSONObject(hypothesisJson)
            val text = json.optString("text", "").trim().lowercase(Locale.ROOT)
            if (text.isEmpty() || text == "[unk]") return
            com.jarvis.assistant.audio.WakeDiagnostics.countFinal()

            // Word-level array must be present: never wake blindly without confidence verification.
            val resultArr = json.optJSONArray("result")
            if (resultArr == null || resultArr.length() == 0) {
                Log.d("JarvisService", "WAKE REJECTED: No word-level result array for '$text'. Ignored.")
                return
            }

            var totalConf = 0.0
            val wordList = mutableListOf<String>()
            val wordConfMap = mutableMapOf<String, Double>()
            for (i in 0 until resultArr.length()) {
                val wObj = resultArr.getJSONObject(i)
                val conf = wObj.optDouble("conf", 0.0)
                val rawWord = wObj.optString("word", "").trim().lowercase(Locale.ROOT)
                val w = rawWord.trim().lowercase(Locale.ROOT)
                if (w.isNotEmpty() && w != "[unk]") {
                    totalConf += conf
                    wordList.add(w)
                    wordConfMap[w] = maxOf(wordConfMap[w] ?: 0.0, conf)
                }
            }

            if (wordList.isEmpty()) return

            val cleanPhrase = wordList.joinToString(" ")
            val avgConf = totalConf / wordList.size
            val firstStart = resultArr.getJSONObject(0).optDouble("start", 0.0)
            val lastEnd = resultArr.getJSONObject(resultArr.length() - 1).optDouble("end", 0.0)
            val duration = lastEnd - firstStart
            Log.i("JarvisService", "Vosk candidate hypothesis: '$cleanPhrase' (words=$wordList, avgConf=$avgConf, duration=${duration}s)")
            if (!com.jarvis.assistant.ultron.UltronBrain.passesConfidence(cleanPhrase, wordConfMap, avgConf)) {
                Log.d("JarvisService", "WAKE REJECTED: '$cleanPhrase' is not ULTRON.")
                com.jarvis.assistant.audio.WakeDiagnostics.record("heard '$cleanPhrase' - not ULTRON")
                return
            }

            // 5. Owner Voice check (if enabled). A single short word gives a weak voice print, so at
            //    wake time we only reject a clearly different speaker. Commands that follow are still
            //    verified by the conversation pipeline (voiced-frame check + verification lease).
            if (preferences.isOwnerVoiceEnabled && preferences.hasOwnerVoiceProfile()) {
                val spkArray = json.optJSONArray("spk")
                if (spkArray != null && spkArray.length() > 0) {
                    val currentVector = FloatArray(spkArray.length()) { i -> spkArray.getDouble(i).toFloat() }
                    val match = com.jarvis.assistant.audio.OwnerVoiceManager.verifySpeakerVector(currentVector, preferences)
                    if (match.isMatch) {
                        if (_isStandby.value) voiceTurnGate.recordWakeMatch(SystemClock.elapsedRealtime())
                        Log.i("JarvisService", "WAKE VERIFIED: Owner voice confirmed for '$cleanPhrase' (distance ${match.distance}).")
                    } else if (match.distance > match.threshold * 1.6f) {
                        Log.w("JarvisService", "WAKE REJECTED: speaker clearly differs (distance ${match.distance} > ${match.threshold * 1.6f}).")
                        com.jarvis.assistant.audio.WakeDiagnostics.record(
                            "heard '$cleanPhrase' - rejected, voice differs from owner (" +
                                String.format(Locale.US, "%.2f", match.distance) + ")"
                        )
                        return
                    } else {
                        Log.i("JarvisService", "WAKE ACCEPTED (borderline voice ${match.distance}); commands will be verified next.")
                        com.jarvis.assistant.audio.WakeDiagnostics.record(
                            "borderline owner voice (" + String.format(Locale.US, "%.2f", match.distance) +
                                ") accepted for short wake word"
                        )
                    }
                } else {
                    Log.i("JarvisService", "WAKE ACCEPTED without voice print (word too short); commands will be verified next.")
                    com.jarvis.assistant.audio.WakeDiagnostics.record("no voice print for short word - accepted, commands still verified")
                }
            }

            Log.i("JarvisService", "Vosk confirmed wake word: '$cleanPhrase' (conf=$avgConf, duration=${duration}s)")
            com.jarvis.assistant.audio.WakeDiagnostics.countAccepted()
            com.jarvis.assistant.audio.WakeDiagnostics.record(
                "WAKE '$cleanPhrase' accepted (confidence " + String.format(Locale.US, "%.2f", avgConf) + ")"
            )
            onWakeWordDetected()
        } catch (e: Exception) {
            Log.e("JarvisService", "Error in checkVoskHypothesis: ${e.message}")
        }
    }

    private var currentFocusRequest: Any? = null

    private fun requestAudioDuckFocus() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .build()
                currentFocusRequest = focusReq
                audioManager.requestAudioFocus(focusReq)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        } catch (e: Exception) {
            Log.w("JarvisService", "Failed to request audio duck focus: ${e.message}")
        }
    }

    private fun abandonAudioDuckFocus() {
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                (currentFocusRequest as? AudioFocusRequest)?.let {
                    audioManager.abandonAudioFocusRequest(it)
                }
                currentFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
        } catch (_: Exception) {}
    }

    private fun onWakeWordDetected() {
        if (!_isStandby.value) return
        if (com.jarvis.assistant.pro.OfflineAssistant.shouldUseOffline(applicationContext)) {
            // No internet: run one limited on-device voice command, then go back to standby.
            vibrateBriefly()
            com.jarvis.assistant.audio.JarvisSoundEffects.playWakeSound()
            exitStandbyListening()
            com.jarvis.assistant.audio.WakeDiagnostics.record("offline wake: listening for an offline command")
            serviceScope.launch(Dispatchers.Main) {
                delay(300)
                com.jarvis.assistant.pro.OfflineAssistant.listenOnce(applicationContext) {
                    serviceScope.launch(Dispatchers.Main) { enterStandby() }
                }
            }
            return
        }
        requestAudioDuckFocus()
        vibrateBriefly()
        com.jarvis.assistant.audio.JarvisSoundEffects.playWakeSound()
        exitStandbyListening()
        currentTurnAssistantText.clear()
        synchronized(currentTurnUserText) { currentTurnUserText.clear() }
        hasSpeechInCurrentUtterance = false
        hasSignalledUtteranceEnd = false
        com.jarvis.assistant.ultron.UltronHealth.detected()
        serviceScope.launch { _wakeEvents.emit(Unit) }
        beginActiveConversation(wakeTriggered = true)
    }

    private fun vibrateBriefly() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(40)
            }
        } catch (_: Exception) {}
    }

    // ---------------------------------------------------------------------
    // Lifecycle plumbing
    // ---------------------------------------------------------------------

    private fun fullStop(userPowerOff: Boolean = true) {
        if (userPowerOff) com.jarvis.assistant.ultron.UltronBrain.onPowerOff()
        stopActiveConversation()
        exitStandbyListening()
        _isStandby.value = false
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld != true) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:JarvisConversation")
                .also { it.acquire(6 * 60 * 60 * 1000L) }
        }
        if (wifiLock?.isHeld != true) {
            val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            wifiLock = wifiManager?.createWifiLock(
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
                },
                "$packageName:JarvisWifi"
            )?.also { it.acquire() }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        wifiLock?.takeIf { it.isHeld }?.release()
        wifiLock = null
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenGate) }
        runCatching { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(defaultNetwork) }
        taskProgressOverlayJob?.cancel()
        taskProgressOverlayJob = null
        taskProgressOverlay?.remove()
        taskProgressOverlay = null
        stopActiveConversation()
        exitStandbyListening()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {}
        tts = null
        try {
            voskSpeechService?.stop()
        } catch (_: Exception) {}
        voskSpeechService = null
        releaseWakeLock()
        serviceScope.cancel()
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // Command and Call Helpers
    // ---------------------------------------------------------------------

    private fun isExplicitShutdownCommand(text: String): Boolean {
        val clean = text.lowercase(Locale.ROOT).trim()
        val patterns = listOf(
            "shut down yourself", "shutdown yourself", "shut yourself down", "shut down jarvis", "shutdown jarvis", "shut jarvis down",
            "shut down ultron", "shutdown ultron", "turn off ultron", "exit ultron", "quit ultron",
            "turn yourself off", "turn off yourself", "turn off jarvis", "power off yourself", "close yourself", "exit jarvis", "quit jarvis",
            "nijeke bondho koro", "nijeke band koro", "bondho hoye jao", "band ho jao", "khud ko band karo", "apne aap ko band karo"
        )
        return patterns.any { containsPhrase(clean, it) }
    }

    /** Part 16: stops EVERYTHING (voice session, wake word, call assistant, screens) and ends the process. */
    private fun shutdownCompletely() {
        try { com.jarvis.assistant.call.CallAssistantService.stopWatch(this) } catch (_: Exception) {}
        try { (application as? JarvisApp)?.finishEverything() } catch (_: Exception) {}
        fullStop()
        android.os.Handler(mainLooper).postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 900)
    }

    private fun isExplicitStandbyCommand(text: String): Boolean {
        val clean = text.lowercase(Locale.ROOT).trim()
        val patterns = listOf(
            "go to background", "go background", "go in background", "go in the background",
            "background me jao", "background mein jao", "send to background", "move to background",
            "minimize", "go home", "go to home", "go to home screen",
            "go to sleep", "sleep jarvis", "sleep ultron", "enter standby", "standby mode", "go to standby",
            "take a break", "so jao"
        )
        return patterns.any { containsPhrase(clean, it) }
    }

    /** Order-independent argument signature (identical calls arrive with JSON keys in different order). */
    private fun normalizedArgsSignature(args: JSONObject): String {
        val keys = mutableListOf<String>()
        val iter = args.keys()
        while (iter.hasNext()) keys.add(iter.next())
        keys.sort()
        return keys.joinToString(",") { k -> "$k=${args.opt(k)}" }
    }

    /** Whole-word/phrase match (so "stop" does not match "stopped"). */
    private fun containsPhrase(text: String, phrase: String): Boolean =
        Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(phrase) + "(?![\\p{L}\\p{N}])").containsMatchIn(text)

    private fun minimizeToHomeScreen() {
        val app = application as? JarvisApp
        val movedBack = app?.moveAppToBack() == true
        if (movedBack) {
            Log.i("JarvisService", "ULTRON foreground activity moved to back safely")
        } else {
            Log.i("JarvisService", "ULTRON going to background standby; leaving active foreground app intact")
        }
    }

    private fun isPhoneCallActive(): Boolean {
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        if (audioManager.mode == AudioManager.MODE_IN_CALL) return true
        try {
            val telephonyManager = getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
            if (telephonyManager != null && telephonyManager.callState != android.telephony.TelephonyManager.CALL_STATE_IDLE) {
                return true
            }
        } catch (_: Exception) {}
        return false
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.i("JarvisService", "onTaskRemoved: App removed from recents. Keeping service alive in foreground.")
        acquireWakeLock()
        ensureMicrophoneForegroundService()
        updateNotification()
        if (!_isSessionOn.value && !_isStandby.value) {
            enterStandby(announce = false)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "ULTRON", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun updateNotification() {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): android.app.Notification {
        val (title, text) = when {
            _isStandby.value -> "ULTRON is in the background" to "Say \"Ultron\" or \"అల్ట్రాన్\" to wake me up"
            _isSessionOn.value && !_connectionStatus.value.equals("LIVE", ignoreCase = true) ->
                "ULTRON is reconnecting" to "Connection: ${_connectionStatus.value}. Requests may not be heard yet."
            _isSessionOn.value && lastResponseTimedOut ->
                "ULTRON did not reply" to "Connection is active. Repeat your request."
            _isSessionOn.value && _conversationState.value == ConversationState.SPEAKING ->
                "ULTRON is replying" to "Audio response is playing"
            _isSessionOn.value && _conversationState.value == ConversationState.THINKING ->
                "ULTRON is thinking" to "Processing your request"
            _isSessionOn.value && _conversationState.value == ConversationState.LISTENING ->
                "ULTRON is listening" to "Speak your request now"
            _isSessionOn.value ->
                "ULTRON is ready" to "Connected. Say your request, or say Ultron."
            else -> "ULTRON" to "Starting up\u2026"
        }
        val contentIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Stop", PendingIntent.getService(
                this, 0, Intent(this, JarvisConversationService::class.java).setAction(ACTION_STOP_ALL),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ))
            .build()
    }
}
