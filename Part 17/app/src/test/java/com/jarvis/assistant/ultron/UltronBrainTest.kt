package com.jarvis.assistant.ultron

import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class UltronBrainTest {
    @Before fun reset() { UltronBrain.resetForTest() }

    @Test fun wakeAcceptsUltronAsSingleWordOnly() {
        assertTrue(UltronBrain.isWakePhrase("Ultron"))
        assertTrue(UltronBrain.isWakePhrase("ultron"))
        assertTrue(UltronBrain.isWakePhrase("అల్ట్రాన్"))
        assertFalse(UltronBrain.isWakePhrase("hey ultron"))
        assertFalse(UltronBrain.voskGrammar().contains("hey ultron"))
        assertFalse(UltronBrain.isWakePhrase("hey ultron"))
        assertFalse(UltronBrain.isWakePhrase("hey"))
        assertFalse(UltronBrain.isWakePhrase("open whatsapp"))
        assertTrue(UltronBrain.passesConfidence("ultron", mapOf("ultron" to 0.62), 0.62))
        assertFalse(UltronBrain.passesConfidence("ultron", mapOf("ultron" to 0.40), 0.80))
        assertFalse(UltronBrain.passesConfidence("అల్ట్రాన్", mapOf("అల్ట్రాన్" to 0.70), 0.40))
    }

    @Test fun startupLinePlaysOnceOnlyForEligibleActivation() {
        assertEquals(UltronBrain.STARTUP_CUE, UltronBrain.cue(UltronBrain.Kind.POWER_ON, false))
        assertNull(UltronBrain.cue(UltronBrain.Kind.POWER_ON, false))
        assertNull(UltronBrain.cue(UltronBrain.Kind.POWER_ON, true))
        assertEquals(UltronBrain.WAKE_CUE, UltronBrain.cue(UltronBrain.Kind.WAKE, false))
        assertNull(UltronBrain.cue(UltronBrain.Kind.WAKE, true))
        assertNull(UltronBrain.cue(UltronBrain.Kind.RECONNECT, false))
        assertNull(UltronBrain.cue(UltronBrain.Kind.UNLOCK, false))
        assertNull(UltronBrain.cue(UltronBrain.Kind.ORDINARY, false))
        assertEquals("నేను అల్ట్రాన్. నీ కోసం సిద్ధంగా ఉన్నాను.", UltronBrain.STARTUP_LINE)
        val identity = UltronBrain.identityPrefix()
        assertTrue(identity.contains(UltronBrain.STARTUP_LINE))
        assertEquals("ఎస్ బాస్!", UltronBrain.WAKE_LINE)
        assertTrue(identity.contains(UltronBrain.WAKE_LINE))
        assertTrue(identity.contains("Use “బాస్” occasionally"))
        assertTrue(identity.contains("Warrior Intelligence"))
        assertTrue(identity.contains("Intelligent failure recovery"))
        assertFalse(identity.contains("You are JARVIS"))
        assertFalse(identity.contains("Yes, Sir"))
        assertEquals("Sir, Saved the note.", com.jarvis.assistant.ultron.UltronPersonality.spoken("Sir, Saved the note."))
        assertTrue(com.jarvis.assistant.ultron.UltronPersonality.spoken("Yes Boss, done Master.").contains("Boss"))
        assertTrue(com.jarvis.assistant.ultron.UltronPersonality.failure("the mic", "retry").contains("మరో మార్గం"))
    }

    @Test fun startupLineSurvivesProcessDeathButNotANewBoot() {
        var boot = ""
        var delivered = false
        UltronBrain.restore("boot-1", "", false) { id, value -> boot = id; delivered = value }
        assertEquals(UltronBrain.STARTUP_CUE, UltronBrain.cue(UltronBrain.Kind.POWER_ON, false))
        assertTrue(delivered)
        UltronBrain.restore("boot-1", boot, delivered) { id, value -> boot = id; delivered = value }
        assertNull(UltronBrain.cue(UltronBrain.Kind.POWER_ON, false))
        assertEquals(UltronBrain.WAKE_CUE, UltronBrain.cue(UltronBrain.Kind.WAKE, false))
        assertNull(UltronBrain.cue(UltronBrain.Kind.RECONNECT, false))
        UltronBrain.restore("boot-2", boot, delivered) { id, value -> boot = id; delivered = value }
        assertEquals(UltronBrain.STARTUP_CUE, UltronBrain.cue(UltronBrain.Kind.POWER_ON, false))
    }

    @Test fun wakeDoesNotConsumeStartupAndRestartAllowsItAgain() {
        assertEquals(UltronBrain.WAKE_CUE, UltronBrain.cue(UltronBrain.Kind.WAKE, false))
        assertEquals(UltronBrain.STARTUP_CUE, UltronBrain.cue(UltronBrain.Kind.POWER_ON, false))
        UltronBrain.onExplicitRestart()
        assertEquals(UltronBrain.STARTUP_CUE, UltronBrain.cue(UltronBrain.Kind.POWER_ON, false))
        UltronBrain.onPowerOff()
        assertEquals(UltronBrain.STARTUP_CUE, UltronBrain.cue(UltronBrain.Kind.POWER_ON, false))
        assertNull(UltronBrain.cue(UltronBrain.Kind.RECONNECT, false))
    }

    @Test fun ultronPrefixStillReachesExistingDeviceCommands() {
        val plain = CommandParser.parse("turn on the flashlight")
        assertEquals(plain.command, CommandParser.parse("Ultron, turn on the flashlight").command)
        assertEquals(plain.command, CommandParser.parse("అల్ట్రాన్, turn on the flashlight").command)
        assertEquals(JarvisCommand.Flash(true), CommandParser.parse("Ultron, turn on the flashlight").command)
        assertEquals(
            CommandParser.parse("volume up").command,
            CommandParser.parse("Ultron, volume up").command
        )
        assertEquals(
            JarvisCommand.OpenApp("whatsapp"),
            CommandParser.directCommand(CommandParser.parse("Ultron, please open WhatsApp"), "open_app")
        )
        assertNull(CommandParser.directCommand(CommandParser.parse("Ultron, don't open YouTube"), "open_app"))
    }

    @Test fun personalityDoesNotReviveRemovedNames() {
        val text = UltronBrain.identityPrefix() + UltronBrain.chatPersona()
        assertTrue(text.contains("You are ULTRON"))
        assertTrue(text.contains("బాస్"))
        assertTrue(text.contains("Your identity is ULTRON only."))
        assertFalse(text.contains("You are JARVIS"))
        assertFalse(text.contains("I am FRIDAY"))
    }
}
