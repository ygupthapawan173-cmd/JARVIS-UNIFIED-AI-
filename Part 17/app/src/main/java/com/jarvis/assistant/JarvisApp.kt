package com.jarvis.assistant

import android.app.Application
import com.jarvis.assistant.audio.VoskModelManager
import com.jarvis.assistant.automation.command.CommandExecutor
import com.jarvis.assistant.automation.contacts.ContactResolver
import com.jarvis.assistant.automation.phone.PhoneControlManager
import com.jarvis.assistant.automation.whatsapp.WhatsAppAssistant
import com.jarvis.assistant.automation.youtube.YouTubeAutomationManager
import com.jarvis.assistant.data.memory.MemoryDatabase
import com.jarvis.assistant.data.memory.MemoryManager
import com.jarvis.assistant.data.memory.MemoryRepository
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.preferences.YouTubePreferences
import com.jarvis.assistant.data.repository.ChatRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class JarvisApp : Application() {

    /** Lives as long as the app process: long jobs (chat replies) must not die with a screen. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var preferences: AppPreferences
        private set

    lateinit var chatRepository: ChatRepository
        private set

    lateinit var memoryDatabase: MemoryDatabase
        private set

    lateinit var memoryRepository: MemoryRepository
        private set

    lateinit var memoryManager: MemoryManager
        private set

    lateinit var youTubePreferences: YouTubePreferences
        private set

    lateinit var youTubeAutomationManager: YouTubeAutomationManager
        private set

    lateinit var contactResolver: ContactResolver
        private set

    lateinit var phoneControlManager: PhoneControlManager
        private set

    lateinit var whatsAppAssistant: WhatsAppAssistant
        private set

    lateinit var commandExecutor: CommandExecutor
        private set

    override fun onCreate() {
        super.onCreate()
        com.jarvis.assistant.ultron.UltronHealth.starting()
        instance = this
        if (com.jarvis.assistant.updates.StartupGuard.arm(this)) return
        preferences = AppPreferences(this)
        // Only retire jobs and credentials belonging to modules removed in 9.1.8.
        val cleanup = getSharedPreferences("retired_modules", MODE_PRIVATE)
        if (!cleanup.getBoolean("v9110", false)) appScope.launch(Dispatchers.IO) {
            val ctx = this@JarvisApp
            runCatching {
                com.jarvis.assistant.pro.ScheduleStore.retireRoutes(ctx)
                com.jarvis.assistant.ai.SecureStore.removeRetiredBridge(ctx)
                check(ctx.deleteSharedPreferences("ultron_task_receipts"))
                androidx.work.WorkManager.getInstance(ctx).cancelAllWorkByTag("ultron-pinky").result.get()
                cleanup.edit().putBoolean("v9110", true).apply()
            }.onFailure { android.util.Log.w("Ultron", "Bridge cleanup will retry on next launch") }
        }
        if (!cleanup.getBoolean("v918", false)) appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val ctx = this@JarvisApp
                ctx.getSystemService(android.app.job.JobScheduler::class.java)?.cancel(7412)
                androidx.work.WorkManager.getInstance(ctx)
                    .cancelAllWorkByTag("com.jarvis.assistant.pro.VoiceBuildWorker").result.get()
                for (name in listOf("jarvis_secure_native_ci", "jarvis_coding_secrets", "quant_alert_job", "evolution_pipeline_1")) {
                    check(ctx.deleteSharedPreferences(name))
                }
                com.jarvis.assistant.ai.SecureStore.forgetRetiredProviders(ctx)
                cleanup.edit().putBoolean("v918",true).apply()
            }.onFailure { android.util.Log.w("Ultron","Module cleanup will retry at next launch") }
        }
        val boot = runCatching {
            android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.BOOT_COUNT)
        }.getOrNull().orEmpty().ifBlank { "0" }
        com.jarvis.assistant.ultron.UltronBrain.restore(boot, preferences.ultronStartupBoot, preferences.ultronStartupDelivered) { id, delivered ->
            preferences.ultronStartupBoot = id
            preferences.ultronStartupDelivered = delivered
        }
        runCatching { com.jarvis.assistant.pro.JvaPlugins.purgeRetired(this) }
        chatRepository = ChatRepository(preferences)

        // Memory System
        memoryDatabase = MemoryDatabase.getInstance(this)
        memoryRepository = MemoryRepository(memoryDatabase.memoryDao())
        memoryManager = MemoryManager(memoryRepository, preferences, chatRepository, appScope)

        // Automation Systems
        youTubePreferences = YouTubePreferences(this)
        youTubeAutomationManager = YouTubeAutomationManager(this, youTubePreferences)
        contactResolver = ContactResolver(this)
        phoneControlManager = PhoneControlManager(this, contactResolver)
        whatsAppAssistant = WhatsAppAssistant(this, contactResolver)

        // Command Engine
        commandExecutor = CommandExecutor(
            phoneManager = phoneControlManager,
            youtubeManager = youTubeAutomationManager,
            whatsappAssistant = whatsAppAssistant,
            memoryManager = memoryManager
        )

        VoskModelManager.init(this, CoroutineScope(Dispatchers.Default))
        com.jarvis.assistant.ai.ChatNotifier.ensureChannel(this)
        com.jarvis.assistant.pro.ScheduledTaskLauncher.watchUnlock(this)
        com.jarvis.assistant.routine.RoutineScheduler.rescheduleAll(this)

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var startedActivities = 0
            private fun shouldApplyTheme(activity: android.app.Activity): Boolean =
                activity !is com.jarvis.assistant.ui.security.ConfirmActivity &&
                    activity !is com.jarvis.assistant.ui.popup.AnswerPopupActivity &&
                    activity !is com.jarvis.assistant.updates.RecoveryActivity

            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {
                if (shouldApplyTheme(activity)) com.jarvis.assistant.util.ThemeManager.applyTheme(activity)
            }
            override fun onActivityStarted(activity: android.app.Activity) {
                startedActivities++
                if (startedActivities == 1) {
                    _isAppForeground.value = true
                }
            }
            override fun onActivityResumed(activity: android.app.Activity) {
                com.jarvis.assistant.ultron.UltronHealth.resumed()
                currentResumedActivity = activity
                if (shouldApplyTheme(activity)) com.jarvis.assistant.util.ThemeManager.applyTheme(activity)
            }
            override fun onActivityPaused(activity: android.app.Activity) {
                if (currentResumedActivity === activity) {
                    currentResumedActivity = null
                }
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) _isAppForeground.value = false
            }
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {
                if (currentResumedActivity === activity) {
                    currentResumedActivity = null
                }
            }
        })
    }

    var currentResumedActivity: android.app.Activity? = null
        private set

    /** Closes every screen of the app (used by the voice command "shut down yourself"). */
    fun finishEverything() {
        try { currentResumedActivity?.finishAffinity() } catch (e: Exception) { }
    }

    fun moveAppToBack(): Boolean {
        val act = currentResumedActivity ?: return false
        return try {
            act.moveTaskToBack(true)
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        private val _isAppForeground = MutableStateFlow(false)
        val isAppForeground: StateFlow<Boolean> = _isAppForeground.asStateFlow()

        lateinit var instance: JarvisApp
            private set
    }
}

