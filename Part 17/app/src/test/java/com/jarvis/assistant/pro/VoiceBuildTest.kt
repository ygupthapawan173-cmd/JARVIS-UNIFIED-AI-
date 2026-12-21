package com.jarvis.assistant.pro

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class VoiceBuildTest {
    @Test fun installRequiresActiveUnlockedScreen() {
        for (verified in listOf(false,true)) for (resumed in listOf(false,true))
            for (unlocked in listOf(false,true))
                assertEquals(verified && resumed && unlocked,VoiceBuild.canInstall(verified,resumed,unlocked))
    }

    @Test fun restartResumesOnlyCurrentWork() {
        val state = JSONObject().put("id","a")
        for (phase in listOf("prepare","test","wait","repair","promote","confirm","release")) {
            state.put("stage",phase)
            assertTrue(VoiceBuild.owns(JSONObject(state.toString()),"a"))
            assertFalse(VoiceBuild.owns(state,"b"))
        }
        for (phase in listOf("ready","stopped","failed","review","green","done")) {
            assertFalse(VoiceBuild.owns(state.put("stage",phase),"a"))
        }
        assertFalse(VoiceBuild.owns(null,"a"))
    }

    @Test fun resumePreservesReviewedContentAndReleaseIdentity() {
        val edits = listOf("ai/ChatEngine.kt","util/WebSearchEngine.kt").map {
            NativeCandidate.Edit(it,"c".repeat(64),"before","after")
        }
        val draft = NativeCandidate.draftFromEdits("a".repeat(40),edits)
        val stored = JSONObject().put("draft",draft.json).put("commit","b".repeat(40)).put("tag","v9.0.6")
        val restored = JSONObject(stored.toString())
        assertEquals(draft,VoiceBuild.decode(restored.getString("draft")))
        assertEquals(NativeCandidate.Promotion("b".repeat(40),"v9.0.6",true), VoiceBuild.release(restored))
        assertTrue(runCatching { VoiceBuild.decode(draft.json.replace("ai/ChatEngine.kt","pro/NativeCandidate.kt")) }.isFailure)
    }
    @Test fun lockDoesNotGrantPermissionToPublish() {
        assertFalse(VoiceBuild.allowPalette(true,"test only"))
        assertFalse(VoiceBuild.allowPalette(true,"మెయిన్ కి పుష్ చేయకు"))
        assertFalse(VoiceBuild.allowPalette(false,"change accent color"))
        assertTrue(VoiceBuild.allowPalette(true,"change accent color"))
    }
}
