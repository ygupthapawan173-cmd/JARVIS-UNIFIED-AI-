package com.jarvis.assistant.pro

import com.jarvis.assistant.updates.RecoveryPolicy
import com.jarvis.assistant.updates.UpdateManifest
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Test
import org.junit.Assert.*

class CodingRecoveryTest {
    @Test fun createInjectRepairAndValidate() {
        val edit = CodingProbe.verifiedEdit("+","+")
        val draft = NativeCandidate.draftFromEdits("a".repeat(40),listOf(edit))
        NativeCandidate.validateDraft(draft)
        assertTrue(NativeCandidate.applyEdit(edit,null).contains("a + b"))
        assertFalse(CodingProbe.passes("-"))
        assertTrue(runCatching { CodingProbe.verifiedEdit("+","-") }.isFailure)
        assertTrue(runCatching { CodingProbe.verifiedEdit("+","+ extra") }.isFailure)
    }
    @Test fun repeatedCrashesOnlyForSameRecentBuild() {
        assertFalse(RecoveryPolicy.triggered(281,280,4,1000,2000))
        assertFalse(RecoveryPolicy.triggered(281,281,2,1000,2000))
        assertFalse(RecoveryPolicy.triggered(281,281,3,1000,601001))
        assertTrue(RecoveryPolicy.triggered(281,281,3,1000,600999))
    }
    @Test fun reservedNumberAndIdentity() {
        val gradle = "// Reserve the following build number\nversionCode = 281\nversionName = \"9.0.2\""
        assertTrue(NativeCandidate.nextVersion(gradle).contains("versionCode = 283"))
        val pin = "a".repeat(64)
        val current = UpdateManifest.ApkIdentity("com.jarvis.assistant","9.0.2",281L,26,setOf(pin))
        val link = UpdateManifest.REPO + "/releases/download/v9.0.2/JARVIS-Recovery-v9.0.2.apk"
        val data = JSONObject().put("versionName","9.0.2").put("versionCode",282).put("fromCode",281)
            .put("purpose","recovery").put("restoreTag","v9.0.1").put("signerSha256",pin)
            .put("assets",JSONArray().put(JSONObject().put("url",link)))
        RecoveryPolicy.validate(data,current)
        assertTrue(runCatching { RecoveryPolicy.validate(data,current.copy(versionCode=282L)) }.isFailure)
        assertTrue(runCatching { RecoveryPolicy.validate(data,current.copy(signers=setOf("bad"))) }.isFailure)
        assertTrue(runCatching { RecoveryPolicy.validate(data.put("restoreTag","v9.0.3"),current) }.isFailure)
    }
}
