package com.jarvis.assistant.ai

/** In-memory timings only, never requests, credentials or responses. */
internal class ProviderHealth {
    private data class Sample(val average: Long, val failures: Int, val until: Long)
    private val stats = mutableMapOf<AiProvider, Sample>()

    @Synchronized fun record(p: AiProvider, elapsed: Long, ok: Boolean, now: Long) {
        val old = stats[p]
        val sample = elapsed.coerceIn(1L, 90000L)
        if (ok) {
            stats[p] = Sample(old?.let { (it.average * 3 + sample) / 4 } ?: sample, 0, 0)
        } else {
            val failures = ((old?.failures ?: 0) + 1).coerceAtMost(5)
            stats[p] = Sample(old?.average ?: 5000, failures, now + (2000L shl failures))
        }
    }

    @Synchronized fun quota(p: AiProvider, now: Long) {
        val old = stats[p] ?: Sample(5000L,1,0L)
        stats[p] = old.copy(until=maxOf(now+60_000L,old.until))
    }

    @Synchronized fun order(chain: List<AiProvider>, fast: Boolean, now: Long): List<AiProvider> {
        val available = chain.filter { (stats[it]?.until ?: 0L) <= now }
        if (available.isEmpty()) return chain.take(1)
        if (!fast || available.first() == AiProvider.CUSTOM) return available
        return available.sortedBy { stats[it]?.average ?: 4500L }
    }

    companion object {
        fun budget(fast: Boolean, strong: Boolean, media: Boolean): Long = when {
            fast && media -> 18000L
            fast -> 12000L
            strong || media -> 65000L
            else -> 30000L
        }
        fun slice(remaining: Long, hasBackup: Boolean): Long =
            if (hasBackup && remaining >= 8000L) remaining * 2 / 3 else remaining
    }
}
