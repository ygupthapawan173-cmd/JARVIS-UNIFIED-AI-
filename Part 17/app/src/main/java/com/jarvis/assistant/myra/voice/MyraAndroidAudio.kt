package com.jarvis.assistant.myra.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat

/**
 * Thread-confined Android PCM adapter, not a foreground service.
 * The future runtime must hold the shared microphone lease throughout use, obtain consent,
 * and wait for the transport setup acknowledgement before opening this adapter.
 * This class does not start wake listening, change audio focus, or start another service.
 */
internal class MyraAndroidAudio(private val context: Context) {
    private val worker = Thread.currentThread()
    private val proof = MyraReleaseProof()
    private val queue = MyraPcmQueue()
    private var input: AudioRecord? = null
    private var output: AudioTrack? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var openAttempted = false
    private var closed = false

    private fun assertWorker() {
        check(Thread.currentThread() === worker) { "MYRA audio must use its owning worker" }
    }

    @SuppressLint("MissingPermission")
    fun open(transportReady: Boolean, hasMicrophoneLease: Boolean): Boolean {
        assertWorker()
        if (closed || openAttempted || !transportReady || !hasMicrophoneLease) return false
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
        openAttempted = true
        try {
            val inMin = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val outMin = AudioTrack.getMinBufferSize(24_000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(inMin > 0 && outMin > 0)
            val record = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(16_000)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(maxOf(inMin * 2, 3200))
                .build()
            input = record
            proof.acquired()
            check(record.state == AudioRecord.STATE_INITIALIZED)
            if (AcousticEchoCanceler.isAvailable()) {
                aec = runCatching { AcousticEchoCanceler.create(record.audioSessionId) }.getOrNull()
                aec?.let { effect -> proof.acquired(); runCatching { effect.enabled = true } }
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = runCatching { NoiseSuppressor.create(record.audioSessionId) }.getOrNull()
                ns?.let { effect -> proof.acquired(); runCatching { effect.enabled = true } }
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(24_000)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(outMin * 2, 4800))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            output = track
            proof.acquired()
            check(track.state == AudioTrack.STATE_INITIALIZED)
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            track.play()
            check(track.playState == AudioTrack.PLAYSTATE_PLAYING)
            return true
        } catch (_: Exception) {
            close()
            return false
        }
    }

    /** 20 ms maximum read, non-blocking. Null means unavailable/error, empty means no samples yet. */
    fun readPcm(hasMicrophoneLease: Boolean): ByteArray? {
        assertWorker()
        if (!hasMicrophoneLease || closed) return null
        val record = input ?: return null
        val buffer = ByteArray(640)
        val count = runCatching { record.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING) }.getOrDefault(-1)
        return if (count < 0 || count > buffer.size || count % 2 != 0) null else buffer.copyOf(count)
    }

    fun enqueue(pcm: ByteArray): Boolean {
        assertWorker()
        return !closed && output != null && queue.offer(pcm)
    }

    fun drainPlayback(): Boolean {
        assertWorker()
        val track = output ?: return false
        if (closed) return false
        return queue.drainOnce { bytes, offset, length ->
            runCatching { track.write(bytes, offset, length, AudioTrack.WRITE_NON_BLOCKING) }.getOrDefault(-1)
        }
    }

    fun interrupt(): Boolean {
        assertWorker()
        queue.clear()
        val track = output ?: return false
        if (closed) return false
        return runCatching { track.pause(); track.flush(); track.play() }.isSuccess
    }

    /** The caller must also confirm socket termination and stop all producers before handing off. */
    fun close(): Boolean {
        assertWorker()
        if (closed) return proof.complete()
        closed = true
        queue.clear()
        input?.let { record ->
            runCatching { if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop() }
            proof.released(runCatching { record.release() }.isSuccess)
        }
        input = null
        output?.let { track ->
            runCatching { track.pause(); track.flush() }
            proof.released(runCatching { track.release() }.isSuccess)
        }
        output = null
        aec?.let { proof.released(runCatching { it.release() }.isSuccess) }
        aec = null
        ns?.let { proof.released(runCatching { it.release() }.isSuccess) }
        ns = null
        return proof.complete()
    }
}
