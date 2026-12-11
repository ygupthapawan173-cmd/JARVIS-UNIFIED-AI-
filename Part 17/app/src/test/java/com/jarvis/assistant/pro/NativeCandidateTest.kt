package com.jarvis.assistant.pro

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NativeCandidateTest {
    @Test fun uniqueExactReplacement() {
        assertEquals("val n = 2\n", NativeCandidate.replaceUnique("val n = 1\n", "n = 1", "n = 2"))
    }

    @Test fun ambiguousMissingAndNoOpRejected() {
        assertNull(NativeCandidate.replaceUnique("aaa", "aa", "b"))
        assertNull(NativeCandidate.replaceUnique("abc", "x", "y"))
        assertNull(NativeCandidate.replaceUnique("abc", "a", "a"))
        assertNull(NativeCandidate.replaceUnique("abc", "", "x"))
    }

    @Test fun versionIncrementPreservesOtherText() {
        val source = "android {\n    versionCode = 161\n    versionName = \"8.0.8\"\n}\n"
        assertEquals("android {\n    versionCode = 162\n    versionName = \"8.0.9\"\n}\n", NativeCandidate.nextVersion(source))
    }

    @Test fun voiceOperationsUseExistingAllowlist() {
        assertEquals(setOf("read_source", "self_upgrade", "self_repair", "add_feature"), NativeCandidate.voiceOperations)
        assertEquals("util/MathSolver.kt", NativeCandidate.voicePath("MathSolver.kt"))
        assertEquals("pro/Planner.kt", NativeCandidate.voicePath("PRO/PLANNER.KT"))
        assertNull(NativeCandidate.voicePath("../MathSolver.kt"))
        assertNull(NativeCandidate.voicePath("network/GeminiLiveWebSocket.kt"))
        assertNull(NativeCandidate.voicePath(""))
    }

    @Test fun utf8Hash() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", NativeCandidate.sha("abc"))
    }
}
