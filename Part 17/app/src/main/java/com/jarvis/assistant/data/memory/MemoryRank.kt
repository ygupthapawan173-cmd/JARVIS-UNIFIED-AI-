package com.jarvis.assistant.data.memory

/** Picks memories that share words with the latest request. No network and no extra model. */
object MemoryRank {
    fun select(query: String, memories: List<String>, limit: Int = 5): List<String> {
        if (memories.isEmpty() || limit <= 0) return emptyList()
        val words = tokens(query)
        if (words.isEmpty()) return memories.take(limit)
        return memories.map { it to score(words, it) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinct()
            .ifEmpty { memories.take(limit) }
            .take(limit)
    }

    private fun score(words: Set<String>, memory: String): Int {
        val found = tokens(memory)
        return words.count { it in found }
    }

    private fun tokens(text: String): Set<String> = text.lowercase()
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.length >= 2 }
        .toSet()
}
