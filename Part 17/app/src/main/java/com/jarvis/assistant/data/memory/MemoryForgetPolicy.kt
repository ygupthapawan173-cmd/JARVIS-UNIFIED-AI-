package com.jarvis.assistant.data.memory

import java.util.Locale

/** Identify only explicitly named profile fields; a general note is not a profile reset. */
internal object MemoryForgetPolicy {
    enum class Field(val keywords: List<String>) {
        SONG(listOf("favorite song", "favourite song", "favorite_song", "నా ఇష్టమైన పాట", "నా ఫేవరెట్ సాంగ్")),
        APP(listOf("favorite app", "favourite app", "favorite_app", "నా ఇష్టమైన యాప్", "నా ఫేవరెట్ యాప్"))
    }

    fun field(query: String): Field? {
        val clean = query.trim().lowercase(Locale.ROOT).removePrefix("my ").trim()
            .replace(Regex("\\s+"), " ").trimEnd('.', '!')
        return Field.values().firstOrNull { clean in it.keywords }
    }
}
