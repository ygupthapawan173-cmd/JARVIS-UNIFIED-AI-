package com.jarvis.assistant.audio

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.vosk.Model
import org.vosk.SpeakerModel
import java.io.File
import java.io.FileOutputStream

object VoskModelManager {
    private const val TAG = "VoskModelManager"

    private val _isModelReady = MutableStateFlow(false)
    val isModelReady: StateFlow<Boolean> = _isModelReady.asStateFlow()

    private val _isSpeakerModelReady = MutableStateFlow(false)
    val isSpeakerModelReady: StateFlow<Boolean> = _isSpeakerModelReady.asStateFlow()

    @Volatile
    var model: Model? = null
        private set

    @Volatile
    var speakerModel: SpeakerModel? = null
        private set

    private val isInitializing = java.util.concurrent.atomic.AtomicBoolean(false)

    fun init(context: Context, scope: CoroutineScope) {
        if (model != null && speakerModel != null) return
        if (!isInitializing.compareAndSet(false, true)) return

        scope.launch(Dispatchers.IO) {
            try {
                // 1. Install speech model into a staging directory. Never expose a
                // partially copied model as the live model after interruption or I/O failure.
                val targetDir = File(context.filesDir, "vosk-model")
                val markerFile = File(targetDir, "am/final.mdl")

                if (!markerFile.exists() || markerFile.length() == 0L) {
                    val stagingDir = File(context.filesDir, "vosk-model.installing")
                    val backupDir = File(context.filesDir, "vosk-model.previous")
                    stagingDir.deleteRecursively()
                    backupDir.deleteRecursively()
                    Log.i(TAG, "Installing Vosk model into staging directory")
                    copyAssetFolder(context.assets, "model-en-us", stagingDir)

                    val stagedMarker = File(stagingDir, "am/final.mdl")
                    if (!stagedMarker.isFile || stagedMarker.length() == 0L) {
                        stagingDir.deleteRecursively()
                        throw java.io.IOException("Vosk model extraction incomplete: am/final.mdl missing")
                    }

                    val hadPrevious = targetDir.exists()
                    if (hadPrevious && !targetDir.renameTo(backupDir)) {
                        stagingDir.deleteRecursively()
                        throw java.io.IOException("Could not move previous Vosk model out of the way")
                    }
                    if (!stagingDir.renameTo(targetDir)) {
                        if (hadPrevious) backupDir.renameTo(targetDir)
                        stagingDir.deleteRecursively()
                        throw java.io.IOException("Could not activate staged Vosk model")
                    }
                    backupDir.deleteRecursively()
                    Log.i(TAG, "Vosk model installed atomically")
                } else {
                    Log.i(TAG, "Vosk model already unpacked at: ${targetDir.absolutePath}")
                }

                val loadedModel = Model(targetDir.absolutePath)
                model = loadedModel
                _isModelReady.value = true
                Log.i(TAG, "Vosk Model ready in memory!")

                // 2. Unpack & load speaker recognition model (x-vector extractor)
                try {
                    val spkTargetDir = File(context.filesDir, "vosk-spk-model")
                    val spkMarkerFile = File(spkTargetDir, "final.ext.raw")

                    if (!spkMarkerFile.exists() || spkMarkerFile.length() == 0L) {
                        Log.i(TAG, "Unpacking Vosk Speaker model to: ${spkTargetDir.absolutePath}")
                        spkTargetDir.deleteRecursively()
                        spkTargetDir.mkdirs()
                        copyAssetFolder(context.assets, "model-spk", spkTargetDir)
                        Log.i(TAG, "Vosk Speaker model unpacked successfully.")
                    } else {
                        Log.i(TAG, "Vosk Speaker model already unpacked at: ${spkTargetDir.absolutePath}")
                    }

                    val loadedSpk = SpeakerModel(spkTargetDir.absolutePath)
                    speakerModel = loadedSpk
                    _isSpeakerModelReady.value = true
                    Log.i(TAG, "Vosk SpeakerModel ready in memory!")
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to load Vosk SpeakerModel: ${e.message}", e)
                }

                isInitializing.set(false)
            } catch (e: Throwable) {
                isInitializing.set(false)
                Log.e(TAG, "FATAL: Failed to load Vosk model: ${e.message}", e)
            }
        }
    }

    private fun copyAssetFolder(assetManager: AssetManager, fromAssetPath: String, toDir: File) {
        val list = assetManager.list(fromAssetPath)
        if (list.isNullOrEmpty()) {
            // Do not swallow copy errors: callers must not treat a partial extraction as valid.
            toDir.parentFile?.mkdirs()
            assetManager.open(fromAssetPath).use { input ->
                FileOutputStream(toDir).use { output -> input.copyTo(output) }
            }
        } else {
            if (!toDir.exists() && !toDir.mkdirs()) {
                throw java.io.IOException("Could not create model directory: ${toDir.absolutePath}")
            }
            for (item in list) {
                val childAsset = if (fromAssetPath.isEmpty()) item else "$fromAssetPath/$item"
                copyAssetFolder(assetManager, childAsset, File(toDir, item))
            }
        }
    }
}
