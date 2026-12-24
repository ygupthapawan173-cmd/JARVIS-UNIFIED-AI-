package com.jarvis.assistant.thor

import com.jarvis.assistant.automation.command.CommandParser
import com.jarvis.assistant.automation.command.JarvisCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ThorBrainTest {
    @Before fun reset() { ThorBrain.resetForTest() }

    @Test fun wakeAcceptsThorWithoutHey() {
        assertTrue(ThorBrain.isWakePhrase("Thor"))
        assertTrue(ThorBrain.isWakePhrase("thor"))
        assertTrue(ThorBrain.isWakePhrase("థోర్"))
        assertTrue(ThorBrain.isWakePhrase("hey thor"))
        assertFalse(ThorBrain.voskGrammar().contains("hey jarvis"))
        assertFalse(ThorBrain.isWakePhrase("hey jarvis"))
        assertFalse(ThorBrain.isWakePhrase("hey"))
        assertFalse(ThorBrain.isWakePhrase("open whatsapp"))
        assertTrue(ThorBrain.passesConfidence("thor", mapOf("thor" to 0.62), 0.62))
        assertFalse(ThorBrain.passesConfidence("thor", mapOf("thor" to 0.40), 0.80))
        assertFalse(ThorBrain.passesConfidence("థోర్", mapOf("థోర్" to 0.70), 0.40))
    }

    @Test fun startupLinePlaysOnceOnlyForEligibleActivation() {
        assertEquals(ThorBrain.STARTUP_CUE, ThorBrain.cue(ThorBrain.Kind.POWER_ON, false))
        assertNull(ThorBrain.cue(ThorBrain.Kind.POWER_ON, false))
        assertNull(ThorBrain.cue(ThorBrain.Kind.POWER_ON, true))
        assertEquals(ThorBrain.WAKE_CUE, ThorBrain.cue(ThorBrain.Kind.WAKE, false))
        assertNull(ThorBrain.cue(ThorBrain.Kind.WAKE, true))
        assertNull(ThorBrain.cue(ThorBrain.Kind.RECONNECT, false))
        assertNull(ThorBrain.cue(ThorBrain.Kind.UNLOCK, false))
        assertNull(ThorBrain.cue(ThorBrain.Kind.ORDINARY, false))
        assertEquals(ThorBrain.STARTUP_LINE, "ఓడిన్ కుమారుడిని నేను. నీ కోసం వేచి ఉన్నాను.")
        val identity = ThorBrain.identityPrefix()
        assertTrue(identity.contains(ThorBrain.STARTUP_LINE))
        assertTrue(identity.contains("చెప్పు మిత్రమా."))
        assertTrue(identity.contains("Never say Boss, Sir, Master, or Commander."))
        assertTrue(identity.contains("Warrior Intelligence"))
        assertTrue(identity.contains("Intelligent failure recovery"))
        assertFalse(identity.contains("You are JARVIS"))
        assertFalse(identity.contains("Yes, Sir"))
        assertEquals("Saved the note.", com.jarvis.assistant.thor.ThorPersonality.spoken("Sir, Saved the note."))
        assertFalse(com.jarvis.assistant.thor.ThorPersonality.spoken("Yes Boss, done Master.").contains("Boss"))
        assertTrue(com.jarvis.assistant.thor.ThorPersonality.failure("the mic", "retry").contains("మరో మార్గం"))
    }

    @Test fun startupLineSurvivesProcessDeathButNotANewBoot() {
        var boot = ""
        var delivered = false
        ThorBrain.restore("boot-1", "", false) { id, value -> boot = id; delivered = value }
        assertEquals(ThorBrain.STARTUP_CUE, ThorBrain.cue(ThorBrain.Kind.POWER_ON, false))
        assertTrue(delivered)
        ThorBrain.restore("boot-1", boot, delivered) { id, value -> boot = id; delivered = value }
        assertNull(ThorBrain.cue(ThorBrain.Kind.POWER_ON, false))
        assertEquals(ThorBrain.WAKE_CUE, ThorBrain.cue(ThorBrain.Kind.WAKE, false))
        assertNull(ThorBrain.cue(ThorBrain.Kind.RECONNECT, false))
        ThorBrain.restore("boot-2", boot, delivered) { id, value -> boot = id; delivered = value }
        assertEquals(ThorBrain.STARTUP_CUE, ThorBrain.cue(ThorBrain.Kind.POWER_ON, false))
    }

    @Test fun wakeDoesNotConsumeStartupAndRestartAllowsItAgain() {
        assertEquals(ThorBrain.WAKE_CUE, ThorBrain.cue(ThorBrain.Kind.WAKE, false))
        assertEquals(ThorBrain.STARTUP_CUE, ThorBrain.cue(ThorBrain.Kind.POWER_ON, false))
        ThorBrain.onExplicitRestart()
        assertEquals(ThorBrain.STARTUP_CUE, ThorBrain.cue(ThorBrain.Kind.POWER_ON, false))
        ThorBrain.onPowerOff()
        assertEquals(ThorBrain.STARTUP_CUE, ThorBrain.cue(ThorBrain.Kind.POWER_ON, false))
        assertNull(ThorBrain.cue(ThorBrain.Kind.RECONNECT, false))
    }

    @Test fun thorPrefixStillReachesExistingDeviceCommands() {
        val plain = CommandParser.parse("turn on the flashlight")
        assertEquals(plain.command, CommandParser.parse("Thor, turn on the flashlight").command)
        assertEquals(plain.command, CommandParser.parse("థోర్, turn on the flashlight").command)
        assertEquals(JarvisCommand.Flash(true), CommandParser.parse("Thor, turn on the flashlight").command)
        assertEquals(
            CommandParser.parse("volume up").command,
            CommandParser.parse("hey thor, volume up").command
        )
        assertEquals(
            JarvisCommand.OpenApp("whatsapp"),
            CommandParser.directCommand(CommandParser.parse("Thor, please open WhatsApp"), "open_app")
        )
        assertNull(CommandParser.directCommand(CommandParser.parse("Thor, don't open YouTube"), "open_app"))
    }

    @Test fun personalityDoesNotReviveRemovedNames() {
        val text = ThorBrain.identityPrefix() + ThorBrain.chatPersona()
        assertTrue(text.contains("You are THOR"))
        assertTrue(text.contains("మిత్రమా"))
        assertTrue(text.contains("not JARVIS"))
        assertTrue(text.contains("not FRIDAY"))
        assertFalse(text.contains("You are JARVIS"))
        assertFalse(text.contains("I am FRIDAY"))
    }
}
