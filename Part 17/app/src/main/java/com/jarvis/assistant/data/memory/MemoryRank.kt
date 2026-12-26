package com.jarvis.assistant.data.memory

/** Picks memories that share words or semantic similarity with the latest request. No network and no extra model. */
object MemoryRank {

    private val SYNONYM_GROUPS = listOf(
        setOf("trip", "travel", "tour", "journey", "vacation", "vizag", "visakhapatnam", "ట్రిప్", "ప్రయాణం"),
        setOf("money", "expense", "spend", "spent", "upi", "rupee", "rupees", "inr", "bill", "bills", "ఖర్చు", "డబ్బు"),
        setOf("birthday", "bday", "born", "janamdin", "పుట్టినరోజు"),
        setOf("meeting", "meet", "calendar", "schedule", "appointment", "మీటింగ్"),
        setOf("medicine", "tablet", "pill", "doctor", "health", "hospital", "మందు", "డాక్టర్"),
        setOf("office", "work", "job", "project", "meeting", "deadline", "ఆఫీస్", "పని"),
        setOf("home", "house", "family", "mom", "amma", "dad", "nanna", "ఇల్లు", "అమ్మ", "నాన్న"),
        setOf("song", "music", "track", "playlist", "పాట"),
        setOf("call", "phone", "dial", "contact", "ring", "కాల్", "ఫోన్")
    )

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

    /** Semantic retrieval combining exact tokens, synonym clusters, and character trigram similarity. */
    fun semanticSelect(query: String, memories: List<String>, limit: Int = 6, allowRecent: Boolean = true): List<String> {
        if (memories.isEmpty() || limit <= 0) return emptyList()
        val qTokens = tokens(query)
        if (qTokens.isEmpty()) return if (allowRecent) memories.take(limit) else emptyList()
        val qExpanded = expandSynonyms(qTokens)
        val qGrams = trigrams(query)

        val scored = memories.distinct().mapIndexed { index, memory ->
            val mTokens = tokens(memory)
            val exact = qTokens.count { it in mTokens }.toDouble()
            val syn = (qExpanded - qTokens).count { it in mTokens }.toDouble() * 0.65
            val mGrams = trigrams(memory)
            val gramSim = if (qGrams.isNotEmpty() && mGrams.isNotEmpty()) {
                qGrams.intersect(mGrams).size.toDouble() / qGrams.union(mGrams).size.toDouble()
            } else 0.0
            val recencyBoost = 1.0 / (1.0 + index * 0.08)
            val total = (exact * 3.0) + (syn * 2.0) + (gramSim * 4.0) + (if (exact > 0 || syn > 0 || gramSim >= 0.14) recencyBoost else 0.0)
            Triple(memory, total, exact > 0 || syn > 0 || gramSim >= 0.14)
        }

        val relevant = scored.filter { it.third }.sortedByDescending { it.second }.map { it.first }
        return if (relevant.isNotEmpty()) relevant.take(limit) else if (allowRecent) memories.take(limit) else emptyList()
    }

    private fun score(words: Set<String>, memory: String): Int {
        val found = tokens(memory)
        return words.count { it in found }
    }

    private fun expandSynonyms(words: Set<String>): Set<String> {
        val out = LinkedHashSet(words)
        for (w in words) {
            for (group in SYNONYM_GROUPS) {
                if (w in group) out.addAll(group)
            }
        }
        return out
    }

    private fun trigrams(text: String): Set<String> {
        val norm = text.lowercase().replace(Regex("\\s+"), " ").trim()
        if (norm.length < 3) return if (norm.isBlank()) emptySet() else setOf(norm)
        val out = HashSet<String>(norm.length)
        for (i in 0..norm.length - 3) out.add(norm.substring(i, i + 3))
        return out
    }

    private fun tokens(text: String): Set<String> = text.lowercase()
        .split(Regex("[^\\p{L}\\p{M}\\p{N}]+"))
        .filter { it.length >= 2 }
        .toSet()
}
