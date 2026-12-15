package com.jarvis.assistant.pro

import org.junit.Assert.*
import org.junit.Test

class VeelaModeControllerTest {
    private val required = VeelaModeController.REQUIRED.toSet()
    @Test fun installedButWrongPersonaIsNotMissing() {
        val r = VeelaModeController().apply(VeelaModeController.Command.ON, required, false)
        assertFalse(r.success)
        assertFalse(r.active)
        assertTrue(r.missing.isEmpty())
        assertEquals(required, r.installed.toSet())
    }
    @Test fun freshRegistryAllowsActivationAfterInstall() {
        val c = VeelaModeController()
        assertFalse(c.apply(VeelaModeController.Command.ON, emptySet(), true).active)
        assertTrue(c.apply(VeelaModeController.Command.ON, required, true).active)
        assertFalse(c.apply(VeelaModeController.Command.STATUS, emptySet(), true).active)
    }
    @Test fun statusDoesNotActivateAndOffResets() {
        val c = VeelaModeController()
        assertFalse(c.apply(VeelaModeController.Command.STATUS, required, true).active)
        assertTrue(c.apply(VeelaModeController.Command.ON, required, true).active)
        assertFalse(c.apply(VeelaModeController.Command.OFF, required, true).active)
    }
    @Test fun resetsForNextSession() {
        val c = VeelaModeController()
        c.apply(VeelaModeController.Command.ON, required, true)
        c.reset()
        assertFalse(c.apply(VeelaModeController.Command.STATUS, required, true).active)
    }
    @Test fun parsesExactCommandsOnly() {
        assertEquals(VeelaModeController.Command.ON, VeelaModeController.parse("వీలా మోడ్ ఆన్ చెయ్"))
        assertEquals(VeelaModeController.Command.ON, VeelaModeController.parse("VEELA   mode on!"))
        assertEquals(VeelaModeController.Command.OFF, VeelaModeController.parse("veela mode off"))
        assertNull(VeelaModeController.parse("do not activate veela mode"))
        assertNull(VeelaModeController.parse("explain how to turn on veela mode"))
    }
}
