package com.jarvis.assistant.ai

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * API keys and other secrets live only in Android-Keystore-encrypted preferences.
 * If the Keystore is unavailable, reads fail closed and writes are rejected; secrets
 * are never written to ordinary SharedPreferences.
 */
object SecureStore {
    private const val TAG = "SecureStore"
    private const val ENCRYPTED_PREFS = "jarvis_secure"
    private const val LEGACY_FALLBACK_PREFS = "jarvis_secure_fallback"

    @Volatile private var cached: SharedPreferences? = null

    @Synchronized
    private fun prefs(c: Context): SharedPreferences {
        cached?.let { return it }
        val app = c.applicationContext
        val key = MasterKey.Builder(app)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val encrypted = EncryptedSharedPreferences.create(
            app,
            ENCRYPTED_PREFS,
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        // Migrate values written by older versions' plaintext fallback, but only after
        // the encrypted store is available and only clear the legacy file after commit.
        val legacy = app.getSharedPreferences(LEGACY_FALLBACK_PREFS, Context.MODE_PRIVATE)
        val oldValues = legacy.all.filterValues { it is String }
        if (oldValues.isNotEmpty()) {
            val editor = encrypted.edit()
            oldValues.forEach { (name, value) ->
                if (!encrypted.contains(name)) editor.putString(name, value as String)
            }
            if (editor.commit()) legacy.edit().clear().commit()
            else Log.e(TAG, "Could not migrate legacy secret preferences; plaintext source was retained")
        }

        cached = encrypted
        return encrypted
    }

    internal fun removeRetiredBridge(c: Context) {
        val store = prefs(c)
        val edit = store.edit()
        store.all.keys.filter { it == "pinky_local_v1" || it == "pinky_history_v1" ||
            it.startsWith("pinky_job_") }.forEach { edit.remove(it) }
        check(edit.commit())
    }

    fun forgetRetiredProviders(c: Context) {
        val old = listOf("openai","anthropic","openrouter","groq","deepseek","mistral","perplexity","custom")
        val legacy = c.getSharedPreferences("jarvis_ai_providers", Context.MODE_PRIVATE).edit()
            .remove("active").remove("cloud_fallback").remove("local_fallback")
        val encrypted = prefs(c).edit()
        for (id in old) {
            legacy.remove("key_$id").remove("model_$id").remove("url_$id")
            encrypted.remove("key_$id")
        }
        check(legacy.commit() && encrypted.commit())
    }

    fun get(c: Context, key: String): String = try {
        prefs(c).getString(key, "") ?: ""
    } catch (e: Exception) {
        Log.e(TAG, "Secure read unavailable; refusing insecure fallback", e)
        ""
    }

    /** Returns false when encrypted storage is unavailable; never writes plaintext. */
    fun put(c: Context, key: String, value: String): Boolean = try {
        prefs(c).edit().putString(key, value).commit()
    } catch (e: Exception) {
        Log.e(TAG, "Secure write unavailable; secret was not stored", e)
        false
    }
}
