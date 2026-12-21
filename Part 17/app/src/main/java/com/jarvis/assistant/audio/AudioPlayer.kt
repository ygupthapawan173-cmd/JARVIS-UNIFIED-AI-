package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

class AudioPlayer(
    private val onPlaybackStateChanged: (isPlaying: Boolean) -> Unit,
    private val onPlaybackAmplitude: (amplitude: Float) -> Unit
) {
    companion object {
        private const val TAG = "AudioPlayer"
        const val SAMPLE_RATE = 24000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
    }

    private var audioTrack: AudioTrack? = null
    private val trackLock = Any()
    private val playbackDrain = PlaybackDrain()
    private val audioQueue = PlaybackQueue()
    private val isRunning = AtomicBoolean(false)
    private val isPlayingState = AtomicBoolean(false)
    private var playbackThread: Thread? = null

    // ---- Part 13: make the spoken voice follow a recorded persona (pitch + speed) ----
    @Volatile private var targetPitchHz = 0f
    @Volatile private var targetSpeed = 1f
    private val pitchHistory = ArrayList<Float>()
    private var appliedPitch = 1f
    private var appliedSpeed = 1f

    private fun loadVoiceTarget() {
        try {
            val app = com.jarvis.assistant.JarvisApp.instance
            val persona = com.jarvis.assistant.data.CustomPersonas.find(app, app.preferences.personality) ?: return
            if (persona.pitchHz in 60..450) targetPitchHz = persona.pitchHz.toFloat()
            targetSpeed = when (persona.pace) { "slow" -> 0.92f; "fast" -> 1.1f; else -> 1f }
        } catch (e: Exception) { /* keep defaults */ }
    }

    /** Measures the pitch of Gemini's own voice on the fly and shifts it towards the recorded person's pitch. */
    private fun measureVoice(chunk: ByteArray) {
        if (targetPitchHz <= 0f || pitchHistory.size >= 8) return
        val n = chunk.size / 2
        if (n < 900) return
        val start = (n - 900) / 2
        val s = ShortArray(900) { i -> ((chunk[2 * (start + i) + 1].toInt() shl 8) or (chunk[2 * (start + i)].toInt() and 0xFF)).toShort() }
        var zero = 0.0
        for (v in s) zero += v.toDouble() * v
        if (zero / 900 < 250000.0) return                 // too quiet to measure
        val minLag = SAMPLE_RATE / 400
        val maxLag = SAMPLE_RATE / 70
        var best = 0.0
        var bestLag = 0
        for (lag in minLag..maxLag) {
            var acc = 0.0
            var k = 0
            while (k + lag < 900) { acc += s[k].toDouble() * s[k + lag]; k++ }
            if (acc > best) { best = acc; bestLag = lag }
        }
        if (bestLag == 0 || best / zero < 0.55) return
        pitchHistory.add(SAMPLE_RATE.toFloat() / bestLag)
    }

    // Sample the first voiced chunks, then tune only at a playback boundary, never mid-word.
    @Volatile var meetingPitch: Float? = null

    private fun applyVoiceTarget(track: AudioTrack) {
        val overridePitch = meetingPitch
        val speed = if (overridePitch != null) 1f else targetSpeed
        val pitch = overridePitch ?: if (pitchHistory.size < 8) 1f else
            (targetPitchHz / pitchHistory.sorted()[pitchHistory.size / 2]).coerceIn(0.7f, 1.45f)
        if (appliedPitch == pitch && appliedSpeed == speed) return
        try {
            track.playbackParams = android.media.PlaybackParams().setPitch(pitch).setSpeed(speed)
            appliedPitch = pitch
            appliedSpeed = speed
        } catch (e: Exception) { Log.w(TAG, "Voice tuning unavailable", e) }
    }

    init {
        initAudioTrack()
        loadVoiceTarget()
    }

    private fun initAudioTrack() {
        val minBufferSize = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        // Keep most queued audio in software, where an interruption can discard it immediately.
        val bufferSize = maxOf(minBufferSize * 2, SAMPLE_RATE / 2) // at least 250 ms, mono PCM16

        // USAGE_MEDIA maps to STREAM_MUSIC, ensuring audio plays strictly through the
        // phone's LOUDSPEAKER (or connected headphones), NEVER the call earpiece speaker.
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(CHANNEL_CONFIG)
            .setEncoding(AUDIO_FORMAT)
            .build()

        // Standard performance mode prevents MediaTek/Qualcomm FastMixer DMA ring buffer underrun loops ("aaaaaaaa")
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        appliedPitch = 1f
        appliedSpeed = 1f
        audioTrack = track
        playbackDrain.reset(track.playbackHeadPosition)
    }

    private val isTurnComplete = AtomicBoolean(false)

    fun notifyTurnStarted() = synchronized(trackLock) {
        audioQueue.beginTurn()
        isTurnComplete.set(false)
    }

    fun notifyTurnComplete() {
        isTurnComplete.set(true)
    }

    fun start() {
        if (!isRunning.compareAndSet(false, true)) return
        playbackThread = Thread {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            } catch (_: Exception) {}
            var lastWriteMs = 0L
            while (isRunning.get()) {
                try {
                    val block = synchronized(trackLock) {
                        val next = audioQueue.poll()
                        if (next != null && !isPlayingState.getAndSet(true)) {
                            onPlaybackStateChanged(true)
                            audioTrack?.let { applyVoiceTarget(it) }
                        }
                        if (next == null && isPlayingState.get()) {
                            val elapsed = android.os.SystemClock.elapsedRealtime() - lastWriteMs
                            val grace = if (isTurnComplete.get()) 120L else 800L
                            val pending = audioTrack?.let { playbackDrain.pending(it.playbackHeadPosition) } == true
                            if (elapsed >= grace && (!pending || elapsed > 3000L)) {
                                if (pending) resetTrackLocked()
                                finishPlaybackLocked()
                            }
                        }
                        next
                    }
                    if (block == null) {
                        Thread.sleep(10)
                    } else {
                        measureVoice(block.pcm)
                        writeToTrack(block)
                        lastWriteMs = android.os.SystemClock.elapsedRealtime()
                    }
                } catch (_: InterruptedException) {
                    break
                } catch (e: Exception) {
                    Log.e(TAG, "Playback failed", e)
                    flush()
                }
            }
        }.apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun enqueueAudio(pcmData: ByteArray) = synchronized(trackLock) {
        if (isRunning.get()) audioQueue.offer(pcmData)
    }

    private fun resetTrackLocked() {
        audioTrack?.let {
            runCatching { it.pause() }
            runCatching { it.flush() }
            playbackDrain.reset(runCatching { it.playbackHeadPosition }.getOrDefault(0))
        }
    }

    private fun finishPlaybackLocked() {
        if (isPlayingState.getAndSet(false)) {
            onPlaybackAmplitude(0f)
            onPlaybackStateChanged(false)
        }
    }

    fun flush() = synchronized(trackLock) {
        audioQueue.clear()
        isTurnComplete.set(true)
        resetTrackLocked()
        finishPlaybackLocked()
    }

    fun isPlaying(): Boolean = synchronized(trackLock) {
        isPlayingState.get() || !audioQueue.isEmpty()
    }

    fun release() = synchronized(trackLock) {
        isRunning.set(false)
        playbackThread?.interrupt()
        playbackThread = null
        audioQueue.clear()
        isPlayingState.set(false)
        resetTrackLocked()
        runCatching { audioTrack?.release() }
        audioTrack = null
    }

    private fun writeToTrack(block: PlaybackQueue.Block) {
        val pcm = block.pcm
        val amplitude = AudioUtils.calculateRmsNormalized(pcm, pcm.size)
        var offset = 0
        var stalled = 0
        var recreated = false
        while (offset < pcm.size) {
            val written = synchronized(trackLock) {
                if (!isRunning.get() || !audioQueue.isCurrent(block)) return
                val track = audioTrack ?: return
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
                // Never wait for the DAC under the lock needed by flush(). Keep the unwritten suffix.
                val n = track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                if (n > 0) {
                    playbackDrain.accepted(n)
                    if (offset == 0) onPlaybackAmplitude(amplitude)
                } else if (n < 0) {
                    if (recreated) error("AudioTrack write failed ($n)")
                    recreated = true
                    runCatching { track.release() }
                    audioTrack = null
                    initAudioTrack()
                    audioTrack?.let { applyVoiceTarget(it) }
                }
                n
            }
            if (written > 0) {
                offset += written
                stalled = 0
            } else {
                if (++stalled > 300) error("AudioTrack stopped accepting PCM")
                Thread.sleep(5)
            }
        }
    }
}
