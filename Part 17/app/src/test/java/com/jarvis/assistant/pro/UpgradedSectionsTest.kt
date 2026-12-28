package com.jarvis.assistant.pro

import com.jarvis.assistant.call.CallAssistantStore
import com.jarvis.assistant.data.memory.MemoryRank
import com.jarvis.assistant.ui.part12.ShareAskActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class UpgradedSectionsTest {

    @Test
    fun semanticMemoryFindsSynonymsAndTypos() {
        val memories = listOf(
            "Buy groceries tomorrow",
            "Booked train tickets for Visakhapatnam vacation in January",
            "Office laptop charger is in bag"
        )
        val hits = MemoryRank.semanticSelect("vizag trip travel", memories, 2)
        assertTrue(hits.first().contains("Visakhapatnam"))
    }

    @Test
    fun offlineQuickMathEvaluatesSafely() {
        assertEquals("The answer is 42.", OfflineAssistant.quickMath("25 + 17"))
        assertEquals("The answer is 60.", OfflineAssistant.quickMath("12 times 5"))
        assertEquals("Cannot divide by zero.", OfflineAssistant.quickMath("10 / 0"))
    }

    @Test
    fun callClassifierDetectsSpamDeliveryUrgent() {
        assertEquals("SPAM", CallAssistantStore.classifyIntent("Pre-approved personal loan offer", "+919876543210"))
        assertEquals("DELIVERY", CallAssistantStore.classifyIntent("Amazon parcel delivery at gate", "+919876543210"))
        assertEquals("URGENT", CallAssistantStore.classifyIntent("Hospital emergency call", "+919876543210"))
        assertTrue(CallAssistantStore.isLikelySpam("Verify your KYC lottery now"))
    }

    @Test
    fun shareSafetyFlagsPhishingAndSuspiciousLinks() {
        val flags = ShareAskActivity.inspectUrlSafety("Your bank KYC blocked! Click http://192.168.1.9/verify.apk immediately")
        assertTrue(flags.any { it.contains("HTTP") })
        assertTrue(flags.any { it.contains("Raw IP") })
        assertTrue(flags.any { it.contains(".apk") })
        assertTrue(flags.any { it.contains("Social-engineering") })
    }

    @Test
    fun expenseTrackerParsesUpiDebitSms() {
        val p = requireNotNull(ExpenseTracker.parseFromText("Rs. 249.50 debited via UPI to Swiggy on 25-12-26"))
        assertEquals(249.50, p.amount, 1e-6)
        assertEquals("Food", p.category)
        assertNull(ExpenseTracker.parseFromText("Rs. 5000 credited to your account"))
    }

    @Test
    fun nseIstSessionLabelMatchesIndianHours() {
        val ist = ZoneId.of("Asia/Kolkata")
        val open = ZonedDateTime.of(2026, 12, 25, 11, 0, 0, 0, ist) // Friday 11:00 IST
        assertTrue(DailyDigest.nseIstSessionLabel(open).contains("Open"))
        val weekend = ZonedDateTime.of(2026, 12, 26, 11, 0, 0, 0, ist) // Saturday
        assertTrue(DailyDigest.nseIstSessionLabel(weekend).contains("Weekend"))
    }

    @Test
    fun encryptedVaultRoundTripAndTamperCheck() {
        val payload = "{\"notes\":[\"hello\"],\"count\":3}"
        val env = com.jarvis.assistant.security.LocalVaultCrypto.encryptPayload(payload, "token-secret-123")
        assertEquals(payload, com.jarvis.assistant.security.LocalVaultCrypto.decryptPayload(env, "token-secret-123"))
        assertNull(com.jarvis.assistant.security.LocalVaultCrypto.decryptPayload(env, "wrong-token"))
        assertTrue(env.optString("salt").isNotBlank())
        assertFalse(env.optString("ct").contains("hello"))
        val old = legacyVault(payload, "shortpw")
        assertEquals(payload, com.jarvis.assistant.security.LocalVaultCrypto.decryptPayload(old, "shortpw"))
    }

    private fun legacyVault(payload: String, passphrase: String): org.json.JSONObject {
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        val key = com.jarvis.assistant.security.LocalVaultCrypto.legacyKey(passphrase)
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(payload.toByteArray())
        return org.json.JSONObject()
            .put("v", 2)
            .put("iv", java.util.Base64.getEncoder().encodeToString(iv))
            .put("ct", java.util.Base64.getEncoder().encodeToString(ct))
    }
}
