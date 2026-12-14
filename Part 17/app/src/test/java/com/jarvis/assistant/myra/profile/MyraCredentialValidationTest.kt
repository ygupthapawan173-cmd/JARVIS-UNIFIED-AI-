package com.jarvis.assistant.myra.profile

import org.junit.Assert.*
import org.junit.Test

class MyraCredentialValidationTest {
    @Test fun rejectsEmptyAndShort() {
        assertFalse(MyraCredentialStore.valid(""))
        assertFalse(MyraCredentialStore.valid("short"))
    }
    @Test fun rejectsWhitespaceAndOversize() {
        assertFalse(MyraCredentialStore.valid("a".repeat(20) + "\n"))
        assertFalse(MyraCredentialStore.valid("a".repeat(513)))
    }
    @Test fun acceptsPrintableTokenShape() {
        assertTrue(MyraCredentialStore.valid("a".repeat(32) + "_-"))
    }
}
