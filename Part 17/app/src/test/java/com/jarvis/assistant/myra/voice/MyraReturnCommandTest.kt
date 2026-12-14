package com.jarvis.assistant.myra.voice

import org.junit.Assert.*
import org.junit.Test

class MyraReturnCommandTest {
    @Test fun requiresExplicitFinalInput() {
        val gate = MyraReturnCommand()
        assertFalse(gate.accept(true, "Hey ", false))
        assertFalse(gate.accept(false, "Jarvis", true))
        assertTrue(gate.accept(true, "Jarvis.", true))
    }
    @Test fun rejectsOutputAndPartial() {
        val gate = MyraReturnCommand()
        assertFalse(gate.accept(false, "switch to jarvis", true))
        assertFalse(gate.accept(true, "switch to jarvis", false))
        assertFalse(gate.accept(true, " later", true))
    }
    @Test fun rejectsSubstringAndResets() {
        val gate = MyraReturnCommand()
        assertFalse(gate.accept(true, "tell me how to stop myra", true))
        assertTrue(gate.accept(true, "STOP MYRA!", true))
    }
    @Test fun oversizedInputCannotBecomeCommandSuffix() {
        val gate = MyraReturnCommand()
        assertFalse(gate.accept(true, "x".repeat(200), false))
        assertFalse(gate.accept(true, "hey jarvis", true))
        assertTrue(gate.accept(true, "return to jarvis", true))
    }
    @Test fun separateFinalBoundaryCanBeEmpty() {
        val gate = MyraReturnCommand()
        assertFalse(gate.accept(true, "hey jarvis", false))
        assertTrue(gate.accept(true, "", true))
    }
}
