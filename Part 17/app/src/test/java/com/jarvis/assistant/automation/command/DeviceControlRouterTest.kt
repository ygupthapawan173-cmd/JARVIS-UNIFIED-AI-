package com.jarvis.assistant.automation.command

import org.junit.Assert.*
import org.junit.Test

class DeviceControlRouterTest {
    @Test fun keysMatchExecutorSemantics() {
        fun key(command: JarvisCommand) = DeviceControlRouter.actionKey(command)
        assertEquals(key(JarvisCommand.Volume(0, true, 1)), key(JarvisCommand.Volume(50, true, 15)))
        assertNotEquals(key(JarvisCommand.Volume(0, true, 1)), key(JarvisCommand.Volume(0, true, -1)))
        assertEquals(key(JarvisCommand.Brightness(100)), key(JarvisCommand.Brightness(200)))
        assertEquals(key(JarvisCommand.OpenApp(" WhatsApp ")), key(JarvisCommand.OpenApp("whatsapp")))
        assertNotEquals(key(JarvisCommand.Flash(true)), key(JarvisCommand.Flash(false)))
        assertNotEquals(key(JarvisCommand.Volume(50)), key(JarvisCommand.Brightness(50)))
        assertNull(key(JarvisCommand.SearchWeb("news")))
    }

    @Test fun distinguishVerifiedReadbackFromDispatch() {
        listOf("Volume set to 40 percent.", "Media volume muted.", "Screen brightness set to 60 percent.",
            "Opened WhatsApp.").forEach {
            assertTrue(CommandParser.controlSucceeded(it))
            assertTrue(CommandParser.controlVerified(it))
        }
        listOf("Navigation requested.", "Flashlight on requested; state not verified.",
            "Flashlight off requested; state not verified.", "Flashlight turned on.", "Flashlight turned off.").forEach {
            assertTrue(CommandParser.controlSucceeded(it))
            assertFalse(CommandParser.controlVerified(it))
        }
        listOf("Could not verify the requested media volume.", "Could not verify the requested screen brightness setting.",
            "Launch requested for WhatsApp; foreground not verified.",
            "Launch requested for WhatsApp, but not verified. Check the unlocked screen.",
            "Launch requested for WhatsApp.", "Already requested this turn. Do not repeat.").forEach {
            assertFalse(CommandParser.controlSucceeded(it))
            assertFalse(CommandParser.controlVerified(it))
        }
    }
}
