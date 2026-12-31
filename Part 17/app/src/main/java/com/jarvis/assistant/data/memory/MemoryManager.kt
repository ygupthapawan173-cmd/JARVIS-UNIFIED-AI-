package com.jarvis.assistant.data.memory

import android.util.Log
import com.jarvis.assistant.data.model.ChatTurn
import com.jarvis.assistant.data.preferences.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale

class MemoryManager(
    private val repository: MemoryRepository,
    private val preferences: AppPreferences,
    private val chatRepository: com.jarvis.assistant.data.repository.ChatRepository,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "MemoryManager"
        private const val MAX_SHORT_TERM_TURNS = 30
    }

    // --- Short-Term Memory (Preloaded with persistent history) ---
    // ChatRepository already loaded its persistent history during construction.
    // Seed synchronously so a delayed preload cannot overwrite a new turn or undo a clear.
    private val shortTermContext = ShortTermContext(chatRepository.turns.value, MAX_SHORT_TERM_TURNS)
    val shortTermHistory: StateFlow<List<ChatTurn>> = shortTermContext.history

    fun addShortTermTurn(userText: String, jarvisText: String) {
        val cleanUser = userText.trim()
        val cleanJarvis = jarvisText.trim()
        if (cleanUser.isEmpty() && cleanJarvis.isEmpty()) return

        shortTermContext.add(ChatTurn(userTranscript = cleanUser, jarvisResponse = cleanJarvis))

        // Trigger automatic semantic extraction on user input
        learnPreferencesFromConversation(cleanUser)
    }

    fun clearShortTermMemory() = shortTermContext.clear()

    fun getShortTermContextSummary(): String = shortTermContext.summary()

    // --- Long-Term Memory (Persistent in SQLite Room Database) ---

    suspend fun rememberFact(rawInput: String): String {
        val clean = rawInput
            .replace(Regex("(?i)^(hey ultron|ultron|అల్ట్రాన్|hey jarvis|jarvis|please)?[,\\s]*(remember that|remember to|remember|yaad rakhna ki|yaad rakhna)\\s*"), "")
            .trim()

        if (clean.isBlank()) {
            return com.jarvis.assistant.ultron.UltronPersonality.spoken("I didn't catch what you'd like me to remember.")
        }

        learnPreferencesFromConversation(clean)

        val lower = clean.lowercase(Locale.ROOT)
        val category = when {
            lower.contains("favorite") || lower.contains("prefer") || lower.contains("like") || lower.contains("song") || lower.contains("music") || lower.contains("app") || lower.contains("pasand") ->
                MemoryEntity.CATEGORY_PREFERENCES
            lower.contains("routine") || lower.contains("gym") || lower.contains("work") || lower.contains("wake up") || lower.contains("sleep") || lower.contains("at ") || lower.contains("pm") || lower.contains("am") ->
                MemoryEntity.CATEGORY_ROUTINES
            lower.contains("name") || lower.contains("birthday") || lower.contains("live in") || lower.contains("age") || lower.contains("i am") || lower.contains("my ") || lower.contains("mera") || lower.contains("meri") ->
                MemoryEntity.CATEGORY_PERSONAL
            lower.contains("call") || lower.contains("contact") || lower.contains("phone") || lower.contains("number") || lower.contains("friend") || lower.contains("brother") || lower.contains("sister") || lower.contains("mom") || lower.contains("dad") || lower.contains("bhai") || lower.contains("dost") ->
                MemoryEntity.CATEGORY_CONTACTS
            else ->
                MemoryEntity.CATEGORY_NOTES
        }

        val key = clean.take(40).trim()
        repository.saveMemory(
            rawText = clean,
            category = category,
            key = key,
            value = clean
        )
        Log.i(TAG, "Saved long-term memory in category '$category'")
        val response = com.jarvis.assistant.ultron.UltronPersonality.spoken("Saved: $clean.")
        chatRepository.addTurn(clean, response)
        return response
    }

    suspend fun forgetFact(query: String): String {
        val clean = query
            .replace(Regex("(?i)^(?:(?:hey|hi|hello|ok|okay)\\s+)?(?:ultron|అల్ట్రాన్|jarvis|please)?\\s*(forget that|forget my|forget about|forget|bhool jao)\\s*"), "")
            .trim()

        if (clean.isBlank()) {
            return "Tell me what you want me to forget."
        }

        val field = MemoryForgetPolicy.field(clean)
        val hadProfileValue = when (field) {
            MemoryForgetPolicy.Field.SONG -> preferences.favoriteSong.isNotBlank()
            MemoryForgetPolicy.Field.APP -> preferences.favoriteApp.isNotBlank()
            null -> false
        }
        val keywords = field?.keywords ?: listOf(clean)
        var deletedCount = KnowledgeGraph.forget(com.jarvis.assistant.JarvisApp.instance, keywords + clean)
        for (keyword in keywords) deletedCount += repository.deleteMemoriesByKeyword(keyword)
        when (field) {
            MemoryForgetPolicy.Field.SONG -> preferences.favoriteSong = ""
            MemoryForgetPolicy.Field.APP -> preferences.favoriteApp = ""
            null -> Unit
        }
        val response = if (deletedCount > 0 || hadProfileValue) {
            "Removed $clean from saved memory. Previous conversation messages are still in chat history."
        } else {
            "I couldn't find any saved memory matching '$clean'."
        }
        chatRepository.addTurn(clean, response)
        return response
    }

    suspend fun getWhatDoYouRemember(): String {
        val all = repository.getAllMemories()
        if (all.isEmpty()) {
            return "Nothing is saved yet. Tell me a fact you want kept."
        }

        val count = all.size
        val topFacts = all.take(6).joinToString(". ") { it.rawText }
        val response = "I remember $count saved facts, including: $topFacts."
        chatRepository.addTurn("What do you remember about me?", response)
        return response
    }

    // --- Direct Recall Responses ---

    suspend fun getBirthdayResponse(): String {
        val bday = preferences.userBirthday
        if (bday.isNotBlank()) {
            val reply = "Your birthday is $bday."
            chatRepository.addTurn("When is my birthday?", reply)
            return reply
        }
        val memories = repository.searchMemories("birthday")
        val mem = memories.firstOrNull()
        if (mem != null) {
            preferences.userBirthday = mem.value
            val reply = "Your birthday is ${mem.value}."
            chatRepository.addTurn("When is my birthday?", reply)
            return reply
        }
        val notSet = "You have not told me your birthday yet. Say 'My birthday is 15th August' and I will save it."
        chatRepository.addTurn("When is my birthday?", notSet)
        return notSet
    }

    fun getFavoriteSongResponse(): String {
        val song = FavoriteSongPolicy.knownFavorite(preferences.favoriteSong)
        val reply = if (song == null) FavoriteSongPolicy.UNKNOWN_MESSAGE else "Your favorite song is $song."
        chatRepository.addTurn("What is my favorite song?", reply)
        return reply
    }

    suspend fun getRoutineResponse(): String {
        val allMemories = repository.getAllMemories()
        val routines = allMemories.filter { it.category == MemoryEntity.CATEGORY_ROUTINES }
        if (routines.isNotEmpty()) {
            val summary = routines.joinToString("; ") { it.rawText }
            val reply = "Your recorded routine: $summary."
            chatRepository.addTurn("What is my routine?", reply)
            return reply
        }
        if (preferences.dailyRoutine.isNotBlank()) {
            val reply = "Your daily routine is: ${preferences.dailyRoutine}."
            chatRepository.addTurn("What is my routine?", reply)
            return reply
        }
        val notSet = "No routine is saved yet. Say 'I wake up at 7 am' or 'I go to the gym at 6 pm' and I will save it."
        chatRepository.addTurn("What is my routine?", notSet)
        return notSet
    }

    // --- Automatic Habit & Preference Learning ---

    fun trackSongPlay(rawQuery: String) {
        val clean = rawQuery
            .replace(Regex("(?i)\\s+(song|video|gana|track|music|audio)$"), "")
            .replace(Regex("(?i)^(play|chalao|bajao)\\s+"), "")
            .trim()

        if (!FavoriteSongPolicy.shouldRecordRequest(clean) || !FavoriteSongPolicy.shouldRecordRequest(rawQuery)) return

        preferences.recordSongPlay(clean)
        Log.i(TAG, "Updated song request statistics")

        scope.launch(Dispatchers.IO) {
            repository.saveMemory(
                rawText = "User requested the song $clean",
                category = MemoryEntity.CATEGORY_PREFERENCES,
                key = "song_$clean",
                value = clean
            )
        }
    }

    fun resolveSongQuery(rawQuery: String): String =
        FavoriteSongPolicy.resolvePlayback(rawQuery, preferences.favoriteSong) ?: rawQuery.trim()

    /**
     * Expanded Semantic Learning Engine: Extracts personal facts, preferences, routines,
     * relationships, and knowledge from spoken user conversation in English and Hinglish.
     * Everything learned is immediately committed to Room Database (MemoryRepository).
     */
    fun learnPreferencesFromConversation(userSpeech: String) {
        val clean = userSpeech.trim()
        if (clean.isBlank() || clean.length < 3) return
        runCatching { KnowledgeGraph.ingestText(com.jarvis.assistant.JarvisApp.instance, clean) }

        scope.launch(Dispatchers.IO) {
            val lower = clean.lowercase(Locale.ROOT)

            // 1. EXPLICIT "REMEMBER THAT" / "YAAD RAKHNA" STATEMENTS
            val rememberMatch = Regex("(?i).*(?:remember\\s+that|remember\\s+to|remember|yaad\\s+rakhna\\s+ki|yaad\\s+rakhna)\\s+(.+)$").find(clean)
            if (rememberMatch != null) {
                val fact = rememberMatch.groupValues[1].trim()
                if (fact.length > 3) {
                    repository.saveMemory(
                        rawText = fact,
                        category = MemoryEntity.CATEGORY_NOTES,
                        key = fact.take(30),
                        value = fact
                    )
                    Log.i(TAG, "Learned explicit fact")
                }
            }

            // 2. USER NAME & IDENTITY
            val nameMatch = Regex("(?i).*\\b(?:my\\s+name\\s+is|call\\s+me|i\\s+am\\s+called|mera\\s+naam\\s+hai|mera\\s+naam)\\s+([a-zA-Z]+)(?:[.,!]|\\s+\$|\\s+hai)?").find(clean)
            if (nameMatch != null) {
                val name = nameMatch.groupValues[1].trim().replaceFirstChar { it.uppercase() }
                if (name.length > 1 && !listOf("jarvis", "sir", "boss", "you", "who", "not").contains(name.lowercase(Locale.ROOT))) {
                    preferences.userName = name
                    repository.saveMemory(
                        rawText = "User's preferred name is $name",
                        category = MemoryEntity.CATEGORY_PERSONAL,
                        key = "user_name",
                        value = name
                    )
                    Log.i(TAG, "Learned user name")
                }
            }

            // 3. BIRTHDAY EXTRACTION (English & Hinglish)
            val bdayMatch = Regex("(?i).*\\b(?:my\\s+birthday\\s+is|born\\s+on|my\\s+bday\\s+is)\\s+(?:on\\s+)?([a-zA-Z0-9\\s,]+?)(?:[.,!]|\$|\\s+sir|\\s+jarvis)").find(clean)
                ?: Regex("(?i).*\\b(?:mera\\s+)?(?:birthday|bday|janamdin)\\s+(?:hai\\s+)?([a-zA-Z0-9\\s]+?)(?:\\s+ko\\s+hai|\\s+ko|\\s+hai)?\$").find(clean)
                ?: Regex("(?i).*\\b([a-zA-Z0-9\\s]+?)\\s+(?:ko\\s+mera\\s+birthday\\s+hai|mera\\s+birthday\\s+hai).*").find(clean)

            if (bdayMatch != null) {
                var bday = bdayMatch.groupValues[1].trim()
                bday = bday.replace(Regex("(?i)^(on|ko|hai)\\s+"), "")
                    .replace(Regex("(?i)\\s+(ko|hai|sir|jarvis|please)$"), "")
                    .trim()
                if (bday.isNotBlank() && bday.length >= 3 && !listOf("sir", "jarvis", "today", "tomorrow", "when").contains(bday.lowercase(Locale.ROOT))) {
                    preferences.userBirthday = bday
                    repository.deleteMemoriesByKeyword("birthday")
                    repository.saveMemory(
                        rawText = "User's birthday is $bday",
                        category = MemoryEntity.CATEGORY_PERSONAL,
                        key = "user_birthday",
                        value = bday
                    )
                    Log.i(TAG, "Learned user birthday")
                }
            }

            // 4. USER LOCATION / RESIDENCE
            val locMatch = Regex("(?i).*\\b(?:i\\s+live\\s+in|i\\s+stay\\s+in|my\\s+hometown\\s+is|my\\s+city\\s+is|main\\s+rehta\\s+hoon|mera\\s+ghar\\s+hai)\\s+([a-zA-Z\\s]+?)(?:[.,!]|\$|\\s+me|\\s+mein)").find(clean)
            if (locMatch != null) {
                val loc = locMatch.groupValues[1].trim().replaceFirstChar { it.uppercase() }
                if (loc.isNotBlank() && loc.length > 2 && !listOf("here", "there", "home", "house").contains(loc.lowercase(Locale.ROOT))) {
                    preferences.userLocation = loc
                    repository.saveMemory(
                        rawText = "User lives in $loc",
                        category = MemoryEntity.CATEGORY_PERSONAL,
                        key = "user_location",
                        value = loc
                    )
                    Log.i(TAG, "Learned user location")
                }
            }

            // 5. USER JOB / PROFESSION
            val jobMatch = Regex("(?i).*\\b(?:i\\s+work\\s+as\\s+(?:a\\s+)?|i\\s+am\\s+a\\s+|my\\s+job\\s+is\\s+(?:a\\s+)?|mera\\s+kaam\\s+hai\\s+)([a-zA-Z\\s]+?)(?:[.,!]|\$|\\s+engineer|\\s+developer|\\s+doctor)").find(clean)
            if (jobMatch != null) {
                val job = jobMatch.groupValues[1].trim()
                if (job.isNotBlank() && job.length > 2 && !listOf("human", "person", "user", "good", "bad").contains(job.lowercase(Locale.ROOT))) {
                    repository.saveMemory(
                        rawText = "User's profession/job is $job",
                        category = MemoryEntity.CATEGORY_PERSONAL,
                        key = "user_profession",
                        value = job
                    )
                    Log.i(TAG, "Learned user profession")
                }
            }

            // 6. FAVORITE SONG LEARNING — only explicit declarations, including Telugu.
            val favoriteSong = FavoriteSongPolicy.declaredFavoriteSong(clean)
            if (favoriteSong != null) {
                preferences.favoriteSong = favoriteSong
                repository.deleteMemoriesByKeyword("favorite_song")
                repository.saveMemory(
                    rawText = "User's favorite song is $favoriteSong",
                    category = MemoryEntity.CATEGORY_PREFERENCES,
                    key = "favorite_song",
                    value = favoriteSong
                )
                Log.i(TAG, "Learned favorite song")
            }

            // 7. FAVORITE APP LEARNING — only explicit declarations.
            val favoriteApp = FavoriteSongPolicy.declaredFavoriteApp(clean)
            if (favoriteApp != null) {
                preferences.favoriteApp = favoriteApp
                repository.saveMemory(
                    rawText = "User's favorite app is $favoriteApp",
                    category = MemoryEntity.CATEGORY_PREFERENCES,
                    key = "favorite_app",
                    value = favoriteApp
                )
                Log.i(TAG, "Learned favorite app")
            }

            // 8. PERSONAL RELATIONSHIPS / CONTACTS
            val contactMatch = Regex("(?i).*\\b([a-zA-Z0-9]+)\\s+is\\s+my\\s+(brother|sister|friend|best\\s+friend|mom|dad|father|mother|cousin|boss|wife|husband)[.,!]?$").find(clean)
                ?: Regex("(?i).*\\b([a-zA-Z0-9]+)\\s+mera\\s+(bhai|dost|yaar|papa|mummy)[.,!]?$").find(clean)
            if (contactMatch != null) {
                val name = contactMatch.groupValues[1].trim().replaceFirstChar { it.uppercase() }
                val relation = contactMatch.groupValues[2].trim()
                if (name.isNotBlank() && name.length > 1 && !listOf("who", "he", "she", "this", "that", "it").contains(name.lowercase(Locale.ROOT))) {
                    repository.saveMemory(
                        rawText = "$name is user's $relation",
                        category = MemoryEntity.CATEGORY_CONTACTS,
                        key = "relation_$name",
                        value = relation
                    )
                    Log.i(TAG, "Learned personal relationship")
                }
            }

            // 9. GENERAL PREFERENCES (e.g. food, vehicles, colors, hobbies)
            val prefMatch = Regex("(?i).*\\b(?:i\\s+love\\s+|i\\s+like\\s+|my\\s+favou?rite\\s+)([a-zA-Z0-9\\s]+?)\\s+(?:is|are)\\s+([a-zA-Z0-9\\s]+?)[.,!]?$").find(clean)
            if (prefMatch != null) {
                val topic = prefMatch.groupValues[1].trim()
                val prefValue = prefMatch.groupValues[2].trim()
                if (topic.isNotBlank() && prefValue.isNotBlank() && topic.length < 25 && prefValue.length < 40 &&
                    topic.lowercase(Locale.ROOT) !in setOf("song", "app")) {
                    repository.saveMemory(
                        rawText = "User's favorite $topic is $prefValue",
                        category = MemoryEntity.CATEGORY_PREFERENCES,
                        key = "pref_${topic.take(20)}",
                        value = prefValue
                    )
                    Log.i(TAG, "Learned general preference")
                }
            }
        }
    }

    suspend fun semanticSearch(query: String, limit: Int = 8): List<MemoryEntity> {
        val all = repository.getAllMemories()
        if (query.isBlank() || all.isEmpty()) return all.take(limit)
        val rankedTexts = MemoryRank.semanticSelect(query, all.map { it.rawText }, limit, allowRecent = false)
        val byText = all.associateBy { it.rawText }
        return rankedTexts.mapNotNull { byText[it] }
    }

    /**
     * Builds the complete prompt context for Gemini Live.
     * Contains:
     * 1. Core Profile
     * 2. All categorized Room database memories (persistent across restarts)
     * 3. Recent 15 conversation turns across sessions (persistent dialogue memory)
     */
    suspend fun getSystemPromptContext(currentQuery: String? = null): String {
        val query = currentQuery ?: shortTermHistory.value.lastOrNull { it.userTranscript.isNotBlank() }?.userTranscript.orEmpty()
        val recentMemories = MemoryRank.semanticSelect(query, repository.getPromptMemories().map { it.rawText }, 6, allowRecent = query.isBlank())
        val favSong = FavoriteSongPolicy.knownFavorite(preferences.favoriteSong) ?: "Not specified yet"
        val sb = StringBuilder("\n[USER PERSONAL PROFILE & MEMORY CORE - PERMANENT STORAGE]:\n")
        sb.append("- User's Preferred Name: ${preferences.userName.ifBlank { "Not specified yet" }}\n")
        sb.append("- User's Birthday: ${preferences.userBirthday.ifBlank { "Not specified yet" }}\n")
        sb.append("- User's Known Favorite Song: $favSong\n")
        sb.append("- User's Favorite App: ${preferences.favoriteApp.ifBlank { "Not specified yet" }}\n")
        if (preferences.userLocation.isNotBlank()) {
            sb.append("- User's Location: ${preferences.userLocation}\n")
        }
        if (preferences.userAge.isNotBlank()) {
            sb.append("- User's Age: ${preferences.userAge} years old\n")
        }
        if (preferences.dailyRoutine.isNotBlank()) {
            sb.append("- User's Daily Routine: ${preferences.dailyRoutine}\n")
        }

        if (recentMemories.isNotEmpty()) {
            sb.append("\n[RECENT PERMANENT MEMORIES FROM DATABASE]:\n")
            recentMemories.forEach { text ->
                sb.append("- ").append(text.take(240)).append('\n')
            }
        }
        val graphBlock = runCatching {
            KnowledgeGraph.promptBlock(com.jarvis.assistant.JarvisApp.instance, query)
        }.getOrDefault("")
        if (graphBlock.isNotBlank()) {
            sb.append('\n').append(graphBlock).append('\n')
        }

        // Persistent Dialogue History across App Restarts
        val recentTurns = chatRepository.turns.value.filterNot { it.userTranscript.trimStart().startsWith("/") }.takeLast(15)
        if (recentTurns.isNotEmpty()) {
            sb.append("\n[PERSISTENT DIALOGUE HISTORY ACROSS APP RESTARTS]:\n")
            sb.append("You remember what was discussed in previous conversations with the user:\n")
            recentTurns.forEach { turn ->
                val u = turn.userTranscript.trim()
                val j = turn.jarvisResponse.trim()
                if (u.isNotBlank() && j.isNotBlank() && u != "(Audio query)" && j != "(Audio response)") {
                    sb.append("User: \"$u\"\n")
                    sb.append("ULTRON: \"$j\"\n")
                }
            }
        }

        return sb.toString()
    }
}
