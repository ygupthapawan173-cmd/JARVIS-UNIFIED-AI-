package com.jarvis.assistant.data.memory

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Long-Term Living Knowledge Graph (Wave 2):
 * Extracts, deduplicates, updates, and queries structured (subject, relation, object) triples
 * so ULTRON remembers interconnected people, work, preferences, and facts cleanly without duplicates.
 */
object KnowledgeGraph {

    data class TripleEdge(
        val subject: String,
        val relation: String,
        val obj: String,
        val updatedAt: Long = System.currentTimeMillis()
    )

    private const val PREFS = "jarvis_knowledge_graph"
    private const val KEY_EDGES = "edges_json"
    private const val MAX_EDGES = 250
    private val topics = mapOf("పాట" to "song", "రంగు" to "color", "భాష" to "language",
        "యాప్" to "app", "ఆహారం" to "food", "ఉంటాను" to "live_in", "పని" to "work_at")

    internal fun normalizeKey(subject: String, relation: String): String =
        subject.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ") +
            "::" +
            relation.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    /** Rule-based fast entity/relation extractor for real-time local graph updates (zero network cost). */
    internal fun extractTriples(text: String, now: Long = System.currentTimeMillis()): List<TripleEdge> {
        val clean = text.trim()
        if (clean.length < 5) return emptyList()
        val found = ArrayList<TripleEdge>()
        if (Regex("""(?i)(?:\b(?:otp|password|passcode|pin|secret|token|api key)\b|ఓటీపీ|పాస్‌వర్డ్|పాస్ వర్డ్|రహస్య)""").containsMatchIn(clean))
            return emptyList()
        val statement = clean.removeSuffix(".").removeSuffix(" అని గుర్తుంచుకో").trim()
        Regex("""నేను ([\p{L}\p{M} ._-]{2,48}?)లో (ఉంటాను|నివసిస్తున్నాను|పని చేస్తున్నాను|పని చేస్తాను)""")
            .matchEntire(statement)?.let {
                found += TripleEdge("User",if (it.groupValues[2].startsWith("పని")) "work_at" else "live_in",
                    it.groupValues[1].trim(),now)
            }
        Regex("""నా (?:ఇష్టమైన|ఫేవరెట్|ఫేవరేట్) (పాట|రంగు|భాష|యాప్|ఆహారం) ([\p{L}\p{M}\p{N} ._-]{2,48})""")
            .matchEntire(statement)?.let {
                found += TripleEdge("User","favorite_" + topics.getValue(it.groupValues[1]),it.groupValues[2].trim(),now)
            }
        Regex("""([\p{L}\p{M} ]{2,30}) నా (స్నేహితుడు|స్నేహితురాలు|బామ్మర్ది|అన్న|తమ్ముడు|చెల్లి|అక్క)""")
            .matchEntire(statement)?.let {
                found += TripleEdge(it.groupValues[1].trim(),"relation_to_user",it.groupValues[2],now)
            }

        // 1. "I work at/in X" / "I live in X" / "I study at X"
        Regex("(?i)\\b(?:i|user)\\s+(live\\s+in|work\\s+at|work\\s+in|study\\s+at|stay\\s+in)\\s+([A-Za-z0-9 &._-]{2,40}?)(?=\\s+(?:and|with|for|but|where|while)\\b|[.,;!?]|$)").find(clean)?.let { m ->
            val rel = m.groupValues[1].trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), "_")
            val obj = m.groupValues[2].trim().trimEnd('.', ',', '!')
            if (obj.isNotBlank()) found += TripleEdge("User", rel, obj, now)
        }

        // 2. "My favorite <topic> is <value>" / "My <field> is <value>"
        Regex("(?i)\\bmy\\s+(?:favorite|favou?rite)\\s+([A-Za-z0-9 ]{2,24}?)\\s+(?:is|are)\\s+([A-Za-z0-9 ,.&_-]{2,50}?)(?=\\s+(?:and|with|for|but)\\b|[.,;!?]|$)").find(clean)?.let { m ->
            val rel = "favorite_" + m.groupValues[1].trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), "_")
            val obj = m.groupValues[2].trim().trimEnd('.', ',', '!')
            if (obj.isNotBlank()) found += TripleEdge("User", rel, obj, now)
        }

        // 3. "<Name> is my <relation>"
        Regex("(?i)\\b([A-Z][a-zA-Z0-9]{1,24})\\s+is\\s+(?:my|user's)\\s+(mom|mother|dad|father|brother|sister|friend|best friend|boss|manager|wife|husband|partner|colleague|doctor|teacher)\\b").find(clean)?.let { m ->
            val name = m.groupValues[1].trim()
            val rel = m.groupValues[2].trim().lowercase(Locale.ROOT).replace(' ', '_')
            found += TripleEdge(name, "relation_to_user", rel, now)
        }

        // 4. "My <relation> is <Name>" / "My <relation> name is <Name>"
        Regex("(?i)\\bmy\\s+(mom|mother|dad|father|brother|sister|boss|manager|wife|husband|partner|doctor)(?:'s)?(?:\\s+name)?\\s+is\\s+([A-Z][a-zA-Z0-9 ]{1,30})").find(clean)?.let { m ->
            val rel = m.groupValues[1].trim().lowercase(Locale.ROOT)
            val name = m.groupValues[2].trim().trimEnd('.', ',', '!')
            if (name.isNotBlank()) found += TripleEdge("User", rel, name, now)
        }

        // 5. Generic "remember that <subject> is <object>"
        Regex("(?i)\\bremember(?:\\s+that)?\\s+([A-Za-z0-9 _-]{2,30})\\s+is\\s+([^.,;!?]{2,60})").find(clean)?.let { m ->
            val subj = m.groupValues[1].trim()
            val obj = m.groupValues[2].trim()
            if (subj.isNotBlank() && obj.isNotBlank() && subj.lowercase(Locale.ROOT) !in setOf("this", "that", "it")) {
                found += TripleEdge(subj, "is", obj, now)
            }
        }
        return found
    }

    /** Deduplicates and updates existing (subject, relation) edges with newer facts cleanly. */
    internal fun mergeEdges(existing: List<TripleEdge>, incoming: List<TripleEdge>): List<TripleEdge> {
        val map = LinkedHashMap<String, TripleEdge>()
        for (e in existing) {
            map[normalizeKey(e.subject, e.relation)] = e
        }
        for (e in incoming) {
            val k = normalizeKey(e.subject, e.relation)
            if ((map[k]?.updatedAt ?: Long.MIN_VALUE) > e.updatedAt) continue
            map.remove(k) // Re-insert at tail so most recently updated stays freshest
            map[k] = e
        }
        val list = map.values.toList()
        return if (list.size > MAX_EDGES) list.takeLast(MAX_EDGES) else list
    }

    internal fun serialize(edges: List<TripleEdge>): String {
        val arr = JSONArray()
        for (e in edges) {
            arr.put(
                JSONObject()
                    .put("s", e.subject)
                    .put("r", e.relation)
                    .put("o", e.obj)
                    .put("t", e.updatedAt)
            )
        }
        return arr.toString()
    }

    internal fun deserialize(raw: String): List<TripleEdge> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<TripleEdge>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val s = o.optString("s").trim()
                val r = o.optString("r").trim()
                val obj = o.optString("o").trim()
                if (s.isNotBlank() && r.isNotBlank() && obj.isNotBlank()) {
                    out += TripleEdge(s, r, obj, o.optLong("t", 0L))
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun searchEdges(edges: List<TripleEdge>, query: String, limit: Int = 8): List<TripleEdge> {
        if (edges.isEmpty()) return emptyList()
        if (limit <= 0) return emptyList()
        if (query.isBlank()) return edges.takeLast(limit).reversed()
        val tokens = query.lowercase(Locale.ROOT).split(Regex("""[^\p{L}\p{M}\p{N}]+"""))
            .filter { it.length >= 2 && it !in setOf("my","the","is","what","నా","ఏమిటి","ఏంటి","నాకు","చెప్పు") }
            .map { topics[it] ?: it }.distinct()
        if (tokens.isEmpty()) return emptyList()
        return edges
            .map { e ->
                val hay = "${e.subject} ${e.relation} ${e.obj}".lowercase(Locale.ROOT)
                val score = tokens.count { hay.contains(it) }
                e to score
            }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<TripleEdge, Int>> { it.second }.thenByDescending { it.first.updatedAt })
            .take(limit)
            .map { it.first }

    }

    @Synchronized
    fun forget(context: Context, keywords: List<String>): Int {
        val edges = all(context)
        val words = keywords.map { it.lowercase(Locale.ROOT).trim() }.filter { it.isNotBlank() }
        val keep = edges.filterNot { e ->
            val hay = "${e.subject} ${e.relation.replace('_',' ')} ${e.obj}".lowercase(Locale.ROOT)
            words.any { word -> hay.contains(word) || topics[word]?.let { e.relation == "favorite_$it" } == true }
        }
        if (keep.size != edges.size) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_EDGES, serialize(keep)).apply()
        return edges.size - keep.size
    }

    @Synchronized
    fun ingestText(context: Context, text: String): Int {
        val extracted = extractTriples(text)
        if (extracted.isEmpty()) return 0
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = deserialize(p.getString(KEY_EDGES, "").orEmpty())
        val updated = mergeEdges(current, extracted)
        p.edit().putString(KEY_EDGES, serialize(updated)).apply()
        return extracted.size
    }

    @Synchronized
    fun upsert(context: Context, subject: String, relation: String, obj: String) {
        if (subject.isBlank() || relation.isBlank() || obj.isBlank()) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = deserialize(p.getString(KEY_EDGES, "").orEmpty())
        val updated = mergeEdges(current, listOf(TripleEdge(subject.trim(), relation.trim(), obj.trim())))
        p.edit().putString(KEY_EDGES, serialize(updated)).apply()
    }

    fun all(context: Context): List<TripleEdge> {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return deserialize(p.getString(KEY_EDGES, "").orEmpty())
    }

    fun query(context: Context, query: String, limit: Int = 8): List<TripleEdge> =
        searchEdges(all(context), query, limit)

    fun promptBlock(context: Context, query: String): String {
        val hits = query(context, query, 8)
        if (hits.isEmpty()) return ""
        return buildString {
            append("[LIVING KNOWLEDGE GRAPH FACTS]\n")
            hits.forEach { append("- ").append(it.subject).append(" --[").append(it.relation).append("]--> ").append(it.obj).append('\n') }
        }.trim()
    }

    fun summary(context: Context, filter: String = ""): String {
        val items = if (filter.isBlank()) all(context).reversed().take(30) else query(context, filter, 30)
        if (items.isEmpty() && filter.isNotBlank()) return "No matching facts."
        if (items.isEmpty()) return "Knowledge Graph is empty yet. Say facts like 'I live in Hyderabad' or 'Ramu is my friend'."
        return "Knowledge Graph (${items.size} linked facts):\n" +
            items.joinToString("\n") { "- ${it.subject} -> ${it.relation} -> ${it.obj}" }
    }
}
