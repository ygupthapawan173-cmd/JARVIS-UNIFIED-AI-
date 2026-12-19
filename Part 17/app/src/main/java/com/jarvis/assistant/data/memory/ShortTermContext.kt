package com.jarvis.assistant.data.memory

import com.jarvis.assistant.data.model.ChatTurn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Bounded in-memory conversation context. History and summary are changed under one lock. */
internal class ShortTermContext(initial: List<ChatTurn>, private val maxTurns: Int = 30, private val maxSummaryChars: Int = 800) {
    init { require(maxTurns > 0 && maxSummaryChars >= 0) }
    private val mutableHistory = MutableStateFlow(initial.takeLast(maxTurns))
    val history = mutableHistory.asStateFlow()
    private val prunedSummary = ArrayDeque<String>()
    private var summaryChars = 0

    @Synchronized fun add(turn: ChatTurn) {
        val next = mutableHistory.value.toMutableList()
        next.add(turn)
        if (next.size > maxTurns) appendPruned(next.removeAt(0))
        mutableHistory.value = next
    }

    @Synchronized fun clear() {
        prunedSummary.clear()
        summaryChars = 0
        mutableHistory.value = emptyList()
    }

    @Synchronized fun summary(): String = prunedSummary.joinToString("").trim()

    private fun appendPruned(turn: ChatTurn) {
        if (maxSummaryChars == 0) return
        val entry = StringBuilder()
        fun appendBounded(text: String) {
            var end = minOf(text.length, maxSummaryChars - entry.length)
            // Do not leave half of a UTF-16 surrogate pair in a truncated summary.
            if (end in 1 until text.length && Character.isHighSurrogate(text[end - 1]) &&
                Character.isLowSurrogate(text[end])) end--
            if (end > 0) entry.append(text, 0, end)
        }
        appendBounded(turn.userTranscript)
        appendBounded(" -> ")
        appendBounded(turn.jarvisResponse)
        appendBounded("; ")
        if (entry.isEmpty()) return
        // Keep recent evicted turns rather than freezing at the first full summary.
        while (prunedSummary.isNotEmpty() && summaryChars > maxSummaryChars - entry.length) {
            summaryChars -= prunedSummary.removeFirst().length
        }
        prunedSummary.addLast(entry.toString())
        summaryChars += entry.length
    }
}
