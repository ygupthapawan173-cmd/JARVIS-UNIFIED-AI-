package com.jarvis.assistant.automation.phone

import com.jarvis.assistant.automation.command.CommandParser
import org.junit.Assert.*
import org.junit.Test

class MediaVolumeControlTest {
    @Test fun coarseStepsReportObservedPercentageAndClampBounds() {
        var level = 8
        fun set(value: Int) = MediaVolumeControl.apply(15, { level }, { level = it }) { _, _ -> value }
        assertEquals("Volume set to 33 percent.", set(5))
        assertEquals("Media volume muted.", set(-1))
        assertEquals(0, level)
        assertTrue(CommandParser.controlSucceeded(set(25)))
        assertEquals(15, level)
    }

    @Test fun ignoredWritesAndUnavailableStreamsAreNotSuccessful() {
        val ignored = MediaVolumeControl.apply(15, { 7 }, {}) { _, _ -> 10 }
        assertFalse(CommandParser.controlSucceeded(ignored))
        val unavailable = MediaVolumeControl.apply(0, { error("read") }, { error("write") }) { _, _ -> 0 }
        assertFalse(CommandParser.controlSucceeded(unavailable))
    }

    @Test fun noWriteAtUpperLimit() {
        val result = MediaVolumeControl.apply(15, { 15 }, { error("write") }) { _, current -> current + 2 }
        assertEquals("Volume set to 100 percent.", result)
    }
}
