package com.jarvis.assistant.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** One local PCM reader, closed before the Live microphone starts. No wake audio is persisted. */
internal object UltronListener {
    private const val HOP = 1280
    private const val RATE = 16000

    private fun model(c: Context, name: String): OrtSession {
        val bytes = c.assets.open("wake/$name.onnx").use { it.readBytes() }
        return OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(1)
            opts.setInterOpNumThreads(1)
            OrtEnvironment.getEnvironment().createSession(bytes, opts)
        }
    }

    private fun infer(session: OrtSession, data: FloatArray, vararg dims: Long): FloatArray {
        OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), FloatBuffer.wrap(data), dims).use { input ->
            session.run(mapOf(session.inputNames.single() to input)).use { outputs ->
                val buf = (outputs.get(0) as OnnxTensor).floatBuffer
                return FloatArray(buf.remaining()).also { buf.get(it) }
            }
        }
    }

    suspend fun listen(c: Context, checkOwner: (ByteArray) -> Boolean): Boolean =
        model(c, "melspectrogram").use { mel ->
            model(c, "embedding_model").use { embed ->
                model(c, "ultron.oww").use { wake ->
                    capture(mel, embed, wake, checkOwner)
                }
            }
        }

    @SuppressLint("MissingPermission")
    private suspend fun capture(mel: OrtSession, embed: OrtSession, wake: OrtSession,
                                checkOwner: (ByteArray) -> Boolean): Boolean {
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val recorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, mono, pcm,
            maxOf(AudioRecord.getMinBufferSize(RATE, mono, pcm), HOP * 10))
        val history = ShortArray(RATE * 2)
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val input = FloatArray(HOP + 480)
            val features = FloatArray(76 * 32) { 1f }
            val window = FloatArray(16 * 96)
            var matches = 0
            var frames = 0
            WakeDiagnostics.record("Ultron • local wake listener ready")
            while (currentCoroutineContext().isActive) {
                history.copyInto(history, 0, HOP)
                var read = 0
                while (read < HOP && currentCoroutineContext().isActive) {
                    val n = recorder.read(history, history.size - HOP + read, HOP - read)
                    check(n > 0) { "Wake microphone unavailable" }
                    read += n
                }
                if (read != HOP) return false
                for (i in input.indices) input[i] = history[history.size - input.size + i].toFloat()
                val spec = infer(mel, input, 1, input.size.toLong())
                check(spec.size >= 256)
                features.copyInto(features, 0, 256)
                for (i in 0 until 256) features[features.size - 256 + i] = spec[spec.size - 256 + i] / 10f + 2f
                val vector = infer(embed, features, 1, 76, 32, 1)
                check(vector.size == 96)
                window.copyInto(window, 0, 96)
                vector.copyInto(window, window.size - 96)
                val score = infer(wake, window, 1, 16, 96).single()
                matches = if (++frames >= 10 && score >= 0.5f) matches + 1 else 0
                if (matches >= 2) {
                    val audio = ByteBuffer.allocate(history.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                    audio.asShortBuffer().put(history)
                    val ok = try { checkOwner(audio.array()) } finally { audio.array().fill(0) }
                    if (ok) return true
                    matches = 0
                    frames = 0
                    window.fill(0f)
                    history.fill(0)
                }
            }
            return false
        } finally {
            history.fill(0)
            runCatching { recorder.stop() }
            recorder.release()
        }
    }
}
