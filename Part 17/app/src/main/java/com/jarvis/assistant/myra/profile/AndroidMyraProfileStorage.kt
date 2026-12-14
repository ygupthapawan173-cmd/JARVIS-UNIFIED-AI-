package com.jarvis.assistant.myra.profile

import android.content.Context

/** Dedicated namespace. This adapter never reads or writes the original assistant preferences. */
class AndroidMyraProfileStorage(context: Context) : MyraProfileStorage {
    private val prefs = context.applicationContext.getSharedPreferences(
        "myra_isolated_profile_v1", Context.MODE_PRIVATE
    )
    /** Cheap revocation check; malformed or missing preference is disabled. */
    internal fun voiceOptedIn(): Boolean = runCatching {
        prefs.getString("schema", null) == "1" && prefs.getString("enabled", null) == "true"
    }.getOrDefault(false)

    override fun read(): Map<String, String> = prefs.all.mapNotNull { (key, value) ->
        (value as? String)?.let { key to it }
    }.toMap()

    /** Call from a worker thread: synchronous commit reports disk persistence failure. */
    override fun replace(values: Map<String, String>): Boolean {
        val editor = prefs.edit().clear()
        values.forEach { (key, value) -> editor.putString(key, value) }
        return editor.commit()
    }
}
