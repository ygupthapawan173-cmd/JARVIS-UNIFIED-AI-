package com.jarvis.assistant.pro

import android.content.Context
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.automation.features.ProductivityStore
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Zero-Cloud End-to-End Encrypted Sync between Phone and paired PC Agent.
 * Uses AES-256-GCM derived from the PhoneLink pairing token so the PC stores an opaque encrypted snapshot.
 */
object PhoneLinkSync {

    private const val GCM_TAG_BITS = 128
    private const val IV_LEN = 12

    internal fun deriveKey(token: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(("thor-sync:" + token).toByteArray(Charsets.UTF_8))

    internal fun encryptPayload(plainText: String, token: String): JSONObject {
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(deriveKey(token), "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ct = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("v", 1)
            .put("iv", Base64.getEncoder().encodeToString(iv))
            .put("ct", Base64.getEncoder().encodeToString(ct))
            .put("updatedAt", System.currentTimeMillis())
    }

    internal fun decryptPayload(envelope: JSONObject, token: String): String? {
        return try {
            val iv = Base64.getDecoder().decode(envelope.getString("iv"))
            val ct = Base64.getDecoder().decode(envelope.getString("ct"))
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(deriveKey(token), "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun pushEncryptedSnapshot(context: Context): JSONObject {
        if (!PhoneLink.isConfigured(context)) return JSONObject().put("ok", false).put("error", "PC is not paired.")
        val token = PhoneLink.token(context)
        val snapshot = JSONObject()
            .put("notes", ProductivityStore.load(ProductivityStore.NOTE))
            .put("todos", ProductivityStore.load(ProductivityStore.TODO))
            .put("expenses", ProductivityStore.load(ProductivityStore.EXPENSE))
            .put("macros", MacroStore.list(context))
            .put("exportedAt", System.currentTimeMillis())
        runCatching {
            val mems = JarvisApp.instance.memoryRepository.getAllMemories()
            val arr = JSONArray()
            mems.take(200).forEach { m ->
                arr.put(JSONObject().put("category", m.category).put("key", m.key).put("value", m.value).put("rawText", m.rawText))
            }
            snapshot.put("memories", arr)
        }
        val envelope = encryptPayload(snapshot.toString(), token)
        val reply = PhoneLink.call(context, "/sync/push", envelope, 20L)
        return if (reply.ok) JSONObject().put("ok", true).put("message", "Encrypted snapshot synced to paired PC.")
        else JSONObject().put("ok", false).put("error", reply.text)
    }

    suspend fun pullEncryptedSnapshot(context: Context): JSONObject {
        if (!PhoneLink.isConfigured(context)) return JSONObject().put("ok", false).put("error", "PC is not paired.")
        val reply = PhoneLink.call(context, "/sync/pull", JSONObject(), 20L)
        if (!reply.ok) return JSONObject().put("ok", false).put("error", reply.text)
        return try {
            val resp = JSONObject(reply.text)
            val envelope = resp.optJSONObject("snapshot") ?: return JSONObject().put("ok", false).put("error", "No sync snapshot on PC yet.")
            val plain = decryptPayload(envelope, PhoneLink.token(context))
                ?: return JSONObject().put("ok", false).put("error", "Decryption failed (pairing key mismatch).")
            JSONObject().put("ok", true).put("data", JSONObject(plain))
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("error", e.message ?: "Invalid sync response")
        }
    }
}
