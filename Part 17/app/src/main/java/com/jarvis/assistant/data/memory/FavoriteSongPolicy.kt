package com.jarvis.assistant.data.memory

import java.util.Locale

/** Keep an explicitly saved favorite separate from playback suggestions and request history. */
internal object FavoriteSongPolicy {
    const val GENERIC_SUGGESTION = "Trending music"
    const val UNKNOWN_MESSAGE = "I don't have a favorite song saved yet. Tell me your favorite song."

    private fun normalized(raw: String): String = raw.trim().lowercase(Locale.ROOT)
        .replace(Regex("\\s+"), " ")

    fun isFavoriteRequest(raw: String): Boolean = normalized(raw) in setOf(
        "my favorite song", "my favourite song", "favorite song", "favourite song",
        "my song", "my favorite", "my favourite", "favorite", "favourite", "something i like", "a song i like",
        "mera favorite gana", "mera favourite gana", "mera favorite song", "mera favourite song",
        "mera favorite", "mera favourite", "mera pasandida gana", "pasandida gana", "mera pasandida", "pasandida", "నా ఇష్టమైన పాట", "నా ఫేవరెట్ సాంగ్"
    )

    fun isGenericRequest(raw: String): Boolean = normalized(raw) in setOf(
        "", "play", "music", "song", "songs", "a song", "video", "videos", "a video",
        "play song", "play video", "trending music"
    )

    fun knownFavorite(saved: String): String? = saved.trim().takeIf { it.isNotEmpty() }

    /** Null denotes a favorite request that cannot be fulfilled from saved preferences. */
    fun resolvePlayback(raw: String, saved: String): String? = when {
        isFavoriteRequest(raw) -> knownFavorite(saved)
        isGenericRequest(raw) -> knownFavorite(saved) ?: GENERIC_SUGGESTION
        else -> raw.trim()
    }

    fun shouldRecordRequest(raw: String): Boolean = !isFavoriteRequest(raw) && !isGenericRequest(raw)

    /** Learn only an explicit, affirmative favorite-song declaration, not playback requests. */
    fun declaredFavoriteSong(raw: String): String? {
        val text = raw.trim()
        if (text.endsWith("?")) return null
        val match = Regex("(?i)^(?:my\\s+favou?rite\\s+song\\s+is\\s+|mera\\s+favou?rite\\s+gana\\s+hai\\s+|mera\\s+pasandida\\s+gana\\s+(?:hai\\s+)?|నా\\s+(?:ఇష్టమైన\\s+పాట|ఫేవరెట్\\s+సాంగ్)\\s+)(.+)$").matchEntire(text) ?: return null
        val title = match.groupValues[1].trim().trimEnd('.', '!', ' ')
        val lower = normalized(title)
        if (title.isBlank() || title.length > 200 || lower == "not" || lower.startsWith("not ") ||
            lower == "none" || lower == "unknown" || lower == "no song" || lower == "hai" ||
            lower == "తెలియదు" || lower == "లేదు" || lower.endsWith(" కాదు") || lower.endsWith(" లేదు")) return null
        return title
    }

    /** A plain usage statement is not an explicit favorite declaration. */
    fun declaredFavoriteApp(raw: String): String? {
        val text = raw.trim()
        if (text.endsWith("?")) return null
        val match = Regex("(?i)^(?:my\\s+favou?rite\\s+app\\s+is\\s+|నా\\s+(?:ఇష్టమైన|ఫేవరెట్)\\s+యాప్\\s+)(.+)$").matchEntire(text)
            ?: return null
        val title = match.groupValues[1].trim().trimEnd('.', '!', ' ')
        val lower = normalized(title)
        if (title.isBlank() || title.length > 100 || lower == "not" || lower.startsWith("not ") ||
            lower == "none" || lower == "unknown" || lower == "no app" || lower.endsWith(" కాదు")) return null
        return title
    }

    fun promptInstructions(saved: String): String {
        val favorite = knownFavorite(saved)
        return if (favorite == null) {
            "No favorite song is saved. If asked for the favorite song, say it is not known and ask for a title; do not invent a favorite. For a generic request for music, offer a recommendation without calling it a favorite."
        } else {
            "The user's saved favorite song is: \"$favorite\". If asked for it, use the saved title. Confirm playback only after the playback tool reports success."
        }
    }
}
