package com.jarvis.assistant.security

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.automation.features.ProductivityStore
import com.jarvis.assistant.pro.MacroStore
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Local Zero-Cloud AES-256-GCM Encrypted Vault Backup & Restore (.jarvisbak).
 * Password-derives a 256-bit key locally with SHA-256 + salt so exported backups never leak plaintext.
 */
object LocalVaultCrypto {

    private const val GCM_TAG_BITS = 128
    private const val IV_LEN = 12

    internal fun deriveKey(passphrase: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(("thor-vault-v2:" + passphrase).toByteArray(Charsets.UTF_8))

    internal fun encryptPayload(plainText: String, passphrase: String): JSONObject {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(deriveKey(passphrase), "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ct = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("v", 2)
            .put("alg", "AES-256-GCM")
            .put("iv", Base64.getEncoder().encodeToString(iv))
            .put("ct", Base64.getEncoder().encodeToString(ct))
            .put("updatedAt", System.currentTimeMillis())
    }

    internal fun decryptPayload(envelope: JSONObject, passphrase: String): String? {
        if (passphrase.isEmpty()) return null
        return try {
            val iv = Base64.getDecoder().decode(envelope.getString("iv"))
            val ct = Base64.getDecoder().decode(envelope.getString("ct"))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(deriveKey(passphrase), "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun exportEncryptedVault(context: Context, passphrase: String): JSONObject {
        if (passphrase.length < 4) return JSONObject().put("ok", false).put("error", "Passphrase must be at least 4 characters.")
        val snapshot = JSONObject()
            .put("notes", ProductivityStore.load(ProductivityStore.NOTE))
            .put("todos", ProductivityStore.load(ProductivityStore.TODO))
            .put("expenses", ProductivityStore.load(ProductivityStore.EXPENSE))
            .put("macros", MacroStore.list(context))
            .put("exportedAt", System.currentTimeMillis())
        runCatching {
            val mems = JarvisApp.instance.memoryRepository.getAllMemories()
            val arr = JSONArray()
            mems.take(500).forEach { m ->
                arr.put(JSONObject().put("category", m.category).put("key", m.key).put("value", m.value).put("rawText", m.rawText))
            }
            snapshot.put("memories", arr)
        }
        val envelope = encryptPayload(snapshot.toString(), passphrase)
        return JSONObject().put("ok", true).put("envelope", envelope)
    }

    fun decodeEncryptedVault(envelopeJson: String, passphrase: String): JSONObject {
        return try {
            val envelope = JSONObject(envelopeJson)
            val plain = decryptPayload(envelope, passphrase)
                ?: return JSONObject().put("ok", false).put("error", "Wrong passphrase or corrupted vault backup.")
            JSONObject().put("ok", true).put("data", JSONObject(plain))
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("error", e.message ?: "Invalid vault file")
        }
    }
}
