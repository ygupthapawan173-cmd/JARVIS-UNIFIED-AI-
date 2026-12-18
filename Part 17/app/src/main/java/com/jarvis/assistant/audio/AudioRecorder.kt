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

    @Volatile private var audioRecord: AudioRecord? = null
    @Volatile private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var automaticGainControl: AutomaticGainControl? = null
    private var recordingJob: Job? = null
    @Volatile private var generation = 0L
    val isMuted = AtomicBoolean(false)

    private val sources = intArrayOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION,
        MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
    private var sourceIndex = 0

    @SuppressLint("MissingPermission")
    private fun openRecord(bufferSize: Int, startIndex: Int = 0): AudioRecord? {
        for (offset in sources.indices) {
            val index = (startIndex + offset) % sources.size
            val source = sources[index]
            var candidate: AudioRecord? = null
            try {
                val record = AudioRecord(source, SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT, bufferSize)
                candidate = record
                check(record.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord not initialized" }
                val session = record.audioSessionId
                echoCanceler = runCatching { AcousticEchoCanceler.create(session) }.getOrNull()
                noiseSuppressor = runCatching { NoiseSuppressor.create(session) }.getOrNull()
                automaticGainControl = runCatching { AutomaticGainControl.create(session) }.getOrNull()
                runCatching { echoCanceler?.enabled = true }
                runCatching { noiseSuppressor?.enabled = true }
                runCatching { automaticGainControl?.enabled = true }
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone did not start" }
                sourceIndex = index
                audioRecord = record
                return record
            } catch (e: Exception) {
                Log.w(TAG, "Cannot open microphone source $source", e)
                closeRecord(candidate)
                if (e is SecurityException) return null
            }
        }
        return null
    }

    // Called only by the owner of the current generation, under the recorder lock.
    private fun closeRecord(record: AudioRecord?) {
        audioRecord = null
        runCatching { record?.stop() }
        runCatching { echoCanceler?.release() }
        runCatching { noiseSuppressor?.release() }
        runCatching { automaticGainControl?.release() }
        echoCanceler = null
        noiseSuppressor = null
        automaticGainControl = null
        runCatching { record?.release() }
    }

    @Synchronized
    fun start(scope: CoroutineScope, onFailure: () -> Unit = {}): Boolean {
        if (!scope.isActive) return false
        if (recordingJob?.isActive == true) return true
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        if (minimum <= 0) return false
        val bufferSize = maxOf(minimum * 4, 32000)
        val token = ++generation
        closeRecord(audioRecord)
        val first = openRecord(bufferSize) ?: return false
        val job = scope.launch(Dispatchers.IO) {
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
            var record = first
            val buffer = ByteArray(CHUNK_SIZE_BYTES)
            val health = CaptureHealth(SAMPLE_RATE * 2)
            while (isActive && token == generation) {
                val n = try { record.read(buffer, 0, buffer.size) } catch (_: Exception) { -1 }
                if (!isActive || token != generation) break
                if (health.needsRestart(n, deadObject = n == AudioRecord.ERROR_DEAD_OBJECT)) {
                    synchronized(this@AudioRecorder) {
                        if (generation != token) return@launch
                        closeRecord(record)
                    }
                    var replacement: AudioRecord? = null
                    while (replacement == null) {
                        val waitMs = health.nextRetryDelayMs() ?: break
                        delay(waitMs)
                        replacement = synchronized(this@AudioRecorder) {
                            if (!isActive || token != generation) return@launch
                            // A source may initialize successfully but never return PCM.
                            openRecord(bufferSize, sourceIndex + 1)
                        }
                    }
                    if (replacement == null) {
                        if (token == generation && isActive) onFailure()
                        return@launch
                    }
                    record = replacement
                } else if (n <= 0) {
                    delay(30)
                } else {
                    try {
                        if (isMuted.get()) onAudioChunk(ByteArray(0), 0f, AudioFrequencyData())
                        else {
                            val freq = AudioUtils.analyzeFrequency(buffer, n, SAMPLE_RATE)
                            if (token == generation) onAudioChunk(buffer.copyOf(n), freq.amplitude, freq)
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Microphone consumer failed", e)
                    }
                }
            }
        }
        recordingJob = job
        job.invokeOnCompletion {
            synchronized(this@AudioRecorder) {
                if (token == generation) {
                    closeRecord(audioRecord)
                    recordingJob = null
                }
            }
        }
        return job.isActive
    }

    @Synchronized
    fun stop() {
        generation++
        recordingJob?.cancel()
        recordingJob = null
        closeRecord(audioRecord)
    }

    fun hasActiveEchoCancellation(): Boolean = try {
        val record = audioRecord
        record != null && record.recordingState == AudioRecord.RECORDSTATE_RECORDING &&
            echoCanceler?.enabled == true && record === audioRecord
    } catch (_: Exception) { false }

    fun setMuted(muted: Boolean) {
        isMuted.set(muted)
    }
}
