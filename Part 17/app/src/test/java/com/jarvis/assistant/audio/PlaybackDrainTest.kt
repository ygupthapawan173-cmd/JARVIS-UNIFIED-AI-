package com.jarvis.assistant.audio
import org.junit.Assert.*
import org.junit.Test
class PlaybackDrainTest {
    @Test fun queuedBytesAreNotRenderedFrames() {
        val drain=PlaybackDrain()
        drain.reset()
        drain.accepted(96000)
        assertTrue(drain.pending(24000))
        assertTrue(drain.pending(47999))
        assertFalse(drain.pending(48000))
    }
    @Test fun flushAndUnsignedHeadWrap() {
        val drain=PlaybackDrain()
        drain.reset(-16)
        drain.accepted(64)
        assertTrue(drain.pending(0))
        assertFalse(drain.pending(16))
        drain.reset()
        assertFalse(drain.pending(0))
    }
}
