package com.jarvis.assistant.data.memory

import com.jarvis.assistant.data.model.ChatTurn
import org.junit.Assert.*
import org.junit.Test

class ShortTermContextTest {
    private fun turn(i: Int) = ChatTurn(id = i.toString(), userTranscript = "user $i", jarvisResponse = "response $i")

    @Test fun seedsLatestHistoryImmediatelyAndKeepsNewTurns() {
        val context = ShortTermContext((1..40).map(::turn))
        assertEquals((11..40).map { it.toString() }, context.history.value.map { it.id })
        context.add(turn(41))
        assertEquals((12..41).map { it.toString() }, context.history.value.map { it.id })
        assertTrue(context.summary().contains("user 11"))
    }

    @Test fun longPrunedInputNeverExceedsSummaryLimitAndClearIsComplete() {
        val context = ShortTermContext(emptyList(), maxTurns = 2, maxSummaryChars = 800)
        context.add(ChatTurn(userTranscript = "తెలుగు".repeat(1000), jarvisResponse = "reply".repeat(1000)))
        context.add(turn(2))
        context.add(turn(3))
        assertTrue(context.summary().length <= 800)
        assertEquals(2, context.history.value.size)
        context.clear()
        assertTrue(context.history.value.isEmpty())
        assertEquals("", context.summary())
        context.add(turn(4))
        assertEquals(listOf("4"), context.history.value.map { it.id })
    }

    @Test fun summaryDoesNotSplitEmojiAtItsBoundary() {
        val context = ShortTermContext(emptyList(), maxTurns = 1, maxSummaryChars = 4)
        context.add(ChatTurn(userTranscript = "abc😀", jarvisResponse = "answer"))
        context.add(turn(2))
        val summary = context.summary()
        assertTrue(summary.length <= 4)
        assertFalse(summary.any { Character.isSurrogate(it) })
    }

    @Test fun longSessionsRetainRecentEvictedTurnsInsteadOfFreezing() {
        val context = ShortTermContext(emptyList(), maxTurns = 1, maxSummaryChars = 48)
        (1..50).forEach { context.add(turn(it)) }
        val summary = context.summary()
        assertTrue(summary.contains("user 49"))
        assertFalse(summary.contains("user 1 ->"))
        assertTrue(summary.length <= 48)
        val disabled = ShortTermContext(emptyList(), maxTurns = 1, maxSummaryChars = 0)
        disabled.add(turn(1))
        disabled.add(turn(2))
        assertEquals("", disabled.summary())
    }

    @Test fun concurrentTurnsStayBoundedAndUnique() {
        val context = ShortTermContext(emptyList())
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val jobs = (1..120).map { i -> pool.submit { context.add(turn(i)) } }
            jobs.forEach { it.get(5, java.util.concurrent.TimeUnit.SECONDS) }
            val history = context.history.value
            assertEquals(30, history.size)
            assertEquals(30, history.map { it.id }.toSet().size)
            assertTrue(context.summary().length <= 800)
        } finally {
            pool.shutdownNow()
        }
    }
}
