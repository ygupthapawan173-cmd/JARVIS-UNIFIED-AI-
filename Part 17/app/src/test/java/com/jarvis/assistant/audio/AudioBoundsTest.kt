package com.jarvis.assistant.audio

import org.junit.Assert.*
import org.junit.Test

class AudioBoundsTest {
    @Test fun oversizeAndNegativeLengthsCannotReadBeyondBuffer() {
        val samples = byteArrayOf(0, 16, 0, -16, 0, 16, 0, -16)
        assertEquals(AudioUtils.calculateRmsNormalized(samples, samples.size), AudioUtils.calculateRmsNormalized(samples, Int.MAX_VALUE), 0f)
        assertEquals(AudioUtils.analyzeFrequency(samples, samples.size), AudioUtils.analyzeFrequency(samples, Int.MAX_VALUE))
        assertEquals(0f, AudioUtils.calculateRmsNormalized(samples, -5), 0f)
        assertEquals(AudioFrequencyData(), AudioUtils.analyzeFrequency(samples, -5))
        assertEquals(0f, AudioUtils.calculateRmsNormalized(byteArrayOf(), 100), 0f)
        assertEquals(AudioFrequencyData(), AudioUtils.analyzeFrequency(byteArrayOf(), 100))
    }

    @Test fun incompletePcmSampleAndInvalidRateAreHandled() {
        val samples = byteArrayOf(0, 16, 0, -16, 0, 16, 0, -16, 127)
        assertEquals(AudioUtils.analyzeFrequency(samples, 8), AudioUtils.analyzeFrequency(samples, 9))
        assertEquals(0f, AudioUtils.analyzeFrequency(samples, 8, 0).pitchHz, 0f)
    }
}
