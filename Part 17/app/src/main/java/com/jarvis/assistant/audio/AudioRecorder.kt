package com.jarvis.assistant.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

class AudioRecorder(
    private val onAudioChunk: (chunk: ByteArray, amplitude: Float, frequencyData: AudioFrequencyData) -> Unit
) {
    companion object {
        private const val TAG = "AudioRecorder"
        const val SAMPLE_RATE = 16000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // Ultra-low latency 20ms chunk: 16000 samples/sec * 0.02s * 2 bytes/sample = 640 bytes
        const val CHUNK_SIZE_BYTES = 640
    }

    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    @Volatile private var echoSessionId = -1
    private var noiseSuppressor: NoiseSuppressor? = null
    private var automaticGainControl: AutomaticGainControl? = null
    private var recordingJob: Job? = null
    private val isRecording = AtomicBoolean(false)
    private var generation = 0L
    private var releaseHealthy = true
    val isMuted = AtomicBoolean(false)

    @SuppressLint("MissingPermission")
    @Synchronized fun start(scope: CoroutineScope): Boolean {
        if (isRecording.get()) return true
        // A cancelled recovery job may still be completing a native call.
        if (recordingJob?.isCompleted == false || !releaseHealthy) return false
        generation = Math.addExact(generation, 1L)

        val minBufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        if (minBufferSize == AudioRecord.ERROR || minBufferSize == AudioRecord.ERROR_BAD_VALUE) {
            Log.e(TAG, "Unable to get valid min buffer size")
            return false
        }

        val bufferSize = maxOf(minBufferSize * 4, 32000)

        return try {
            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufferSize
            )

            audioRecord = record
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord initialization failed")
                stop()
                return false
            }

            val sessionId = record.audioSessionId
            if (AcousticEchoCanceler.isAvailable()) {
                try {
                    echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply {
                        enabled = true
                    }
                    if (echoCanceler?.enabled == true) {
                        echoSessionId = sessionId
                        Log.i(TAG, "Hardware AcousticEchoCanceler enabled on session $sessionId")
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to enable AcousticEchoCanceler: ${e.message}")
                }
            }

            if (NoiseSuppressor.isAvailable()) {
                try {
                    noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply {
                        enabled = true
                    }
                    Log.i(TAG, "Hardware NoiseSuppressor enabled on session $sessionId")
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to enable NoiseSuppressor: ${e.message}")
                }
            }

            if (AutomaticGainControl.isAvailable()) {
                try {
                    automaticGainControl = AutomaticGainControl.create(sessionId)?.apply {
                        enabled = true
                    }
                    Log.i(TAG, "Hardware AutomaticGainControl enabled on session $sessionId")
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to enable AutomaticGainControl: ${e.message}")
                }
            }

            record.startRecording()
            audioRecord = record
            isRecording.set(true)

            recordingJob = scope.launch(Dispatchers.IO) {
                try {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                } catch (_: Exception) {}
                val buffer = ByteArray(CHUNK_SIZE_BYTES)
                var currentRecord: AudioRecord? = record
                while (isActive && isRecording.get()) {
                    var consecutiveErrors = 0
                    while (isActive && isRecording.get() && currentRecord != null) {
                        try {
                            val readBytes = currentRecord.read(buffer, 0, buffer.size)
                            if (readBytes > 0) {
                                consecutiveErrors = 0
                                val freq = AudioUtils.analyzeFrequency(buffer, readBytes, SAMPLE_RATE)
                                if (!isMuted.get()) {
                                    val chunkCopy = buffer.copyOf(readBytes)
                                    onAudioChunk(chunkCopy, freq.amplitude, freq)
                                } else {
                                    onAudioChunk(ByteArray(0), 0f, AudioFrequencyData())
                                }
                            } else if (readBytes < 0) {
                                consecutiveErrors++
                                Log.w(TAG, "AudioRecord read error code: $readBytes (error count: $consecutiveErrors)")
                                delay(40)
                                if (consecutiveErrors > 10 && isRecording.get()) {
                                    Log.e(TAG, "Consecutive AudioRecord read errors exceeded limit. Attempting auto-recovery...")
                                    break
                                }
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Exception during AudioRecord read loop: ${e.message}", e)
                            delay(50)
                        }
                    }

                    // Auto-recovery if broken but still meant to be recording:
                    if (isActive && isRecording.get()) {
                        delay(400)
                        val recovered = synchronized(this@AudioRecorder) {
                            if (!isActive || !isRecording.get()) {
                                false
                            } else {
                                echoSessionId = -1
                                val oldReleased = runCatching { currentRecord?.release() }.isSuccess
                                releaseHealthy = releaseHealthy && oldReleased
                                currentRecord = null
                                audioRecord = null
                                var candidate: AudioRecord? = null
                                try {
                                    // Recovery and stop share the same monitor; a stopped worker
                                    // cannot install or start a replacement recorder.
                                    check(oldReleased)
                                    val newRecord = AudioRecord(
                                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                                        SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT, bufferSize
                                    )
                                    candidate = newRecord
                                    if (newRecord.state != AudioRecord.STATE_INITIALIZED) {
                                        false
                                    } else {
                                        try {
                                            val oldEffectReleased = runCatching { echoCanceler?.release() }.isSuccess
                                            releaseHealthy = releaseHealthy && oldEffectReleased
                                            echoCanceler = if (AcousticEchoCanceler.isAvailable()) {
                                                AcousticEchoCanceler.create(newRecord.audioSessionId)?.apply { enabled = true }
                                            } else null
                                            if (echoCanceler?.enabled == true) echoSessionId = newRecord.audioSessionId
                                        } catch (e: Exception) {
                                            echoSessionId = -1
                                            Log.w(TAG, "AEC unavailable after recorder recovery")
                                        }
                                        newRecord.startRecording()
                                        currentRecord = newRecord
                                        audioRecord = newRecord
                                        candidate = null
                                        Log.i(TAG, "AudioRecord successfully auto-recovered and restarted!")
                                        true
                                    }
                                } catch (_: Exception) {
                                    Log.e(TAG, "AudioRecord auto-recovery failed")
                                    false
                                } finally {
                                    candidate?.let { failed ->
                                        val released = runCatching { failed.release() }.isSuccess
                                        releaseHealthy = releaseHealthy && released
                                    }
                                }
                            }
                        }
                        if (!recovered && isActive && isRecording.get()) delay(1000)
                    }
                }
            }
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error starting AudioRecord: ${e.message}", e)
            stop()
            false
        }
    }

    @Synchronized fun stop() {
        echoSessionId = -1
        isRecording.set(false)
        // Retain the job reference so a handoff can await its actual completion.
        recordingJob?.cancel()
        fun release(action: () -> Unit) {
            val ok = runCatching(action).isSuccess
            releaseHealthy = releaseHealthy && ok
        }
        echoCanceler?.let { effect -> release { effect.release() } }
        noiseSuppressor?.let { effect -> release { effect.release() } }
        automaticGainControl?.let { effect -> release { effect.release() } }
        echoCanceler = null
        noiseSuppressor = null
        automaticGainControl = null
        audioRecord?.let { record ->
            runCatching {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            }
            release { record.release() }
        }
        audioRecord = null
    }

    /**
     * Positive recorder-only release evidence. Call from a coroutine, not the audio worker.
     * The host must retain its global microphone lease and independently stop playback,
     * Vosk, network and other producer jobs. A timeout or native release failure is not proof.
     */
    suspend fun stopAndAwaitRelease(timeoutMs: Long = 5_000L): Boolean {
        require(timeoutMs > 0)
        val (job, stoppedGeneration) = synchronized(this) {
            stop()
            recordingJob to generation
        }
        if (job != null && withTimeoutOrNull(timeoutMs) { job.join(); true } != true) return false
        return synchronized(this) {
            generation == stoppedGeneration && !isRecording.get() &&
                audioRecord == null && releaseHealthy && job?.isCompleted != false
        }
    }

    fun hasActiveEchoCancellation(): Boolean = try {
        val record = audioRecord
        isRecording.get() && record != null && echoSessionId == record.audioSessionId &&
            echoCanceler?.enabled == true
    } catch (_: Exception) { false }

    fun setMuted(muted: Boolean) {
        isMuted.set(muted)
    }
}
