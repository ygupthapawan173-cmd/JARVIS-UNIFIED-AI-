package com.jarvis.assistant.nexus

import org.junit.Assert.assertEquals
import org.junit.Test
import com.jarvis.assistant.nexus.NexusPreviewPolicy.Mode

class NexusPreviewPolicyTest {
    private fun mode(
        foreground: Boolean = true,
        unlocked: Boolean = true,
        saver: Boolean = false,
        battery: Int? = 80,
        thermal: Boolean = false
    ) = NexusPreviewPolicy.evaluate(foreground, unlocked, saver, battery, thermal)

    @Test fun normal() { assertEquals(Mode.AVAILABLE, mode()) }
    @Test fun locked() { assertEquals(Mode.LOCKED, mode(unlocked = false)) }
    @Test fun background() { assertEquals(Mode.BACKGROUND, mode(foreground = false)) }
    @Test fun saver() { assertEquals(Mode.POWER_SAVER, mode(saver = true)) }
    @Test fun batteryBoundary() { assertEquals(Mode.LOW_BATTERY, mode(battery = 15)) }
    @Test fun aboveBoundary() { assertEquals(Mode.AVAILABLE, mode(battery = 16)) }
    @Test fun thermal() { assertEquals(Mode.THERMAL_LIMIT, mode(thermal = true)) }
    @Test fun unknownBattery() { assertEquals(Mode.AVAILABLE, mode(battery = null)) }
    @Test fun lockTakesPriority() { assertEquals(Mode.LOCKED, mode(unlocked = false, thermal = true)) }
}
