package com.jarvis.assistant.myra.profile

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Isolated Android Keystore-backed MYRA key slot. No reads from JARVIS or VEELA preferences. */
internal class MyraCredentialStore(context: Context) {
    private val app = context.applicationContext
    private fun prefs() = EncryptedSharedPreferences.create(
        app, "myra_credentials_v1",
        MasterKey.Builder(app, "myra_master_key_v1")
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    /** Worker only; exceptions must be treated as unavailable, not silently replaced with a shared key. */
    fun read(): String? = prefs().getString("live_api_key", null)?.takeIf { valid(it) }
    fun save(key: String): Boolean {
        val clean = key.trim()
        if (!valid(clean)) return false
        return prefs().edit().putString("live_api_key", clean).commit()
    }
    fun clear(): Boolean = prefs().edit().remove("live_api_key").commit()

    companion object {
        internal fun valid(key: String): Boolean =
            key.length in 16..512 && key.all { it in '!'..'~' }
    }
}
