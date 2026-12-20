package com.jarvis.assistant.ui.part12

internal object StoreSearch {
    private val spaces = Regex("\\s+")
    fun matches(query: String, vararg fields: String): Boolean =
        query.trim().split(spaces).all { token ->
            fields.any { it.contains(token, ignoreCase = true) }
        }
}
