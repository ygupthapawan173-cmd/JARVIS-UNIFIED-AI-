package com.jarvis.assistant.myra.voice

import java.util.ArrayDeque

/** Single-worker queue. Never allow an unbounded playback backlog or a partial PCM sample. */
internal class MyraPcmQueue(private val maxBytes: Int = 48_000) {
    init { require(maxBytes >= 2 && maxBytes % 2 == 0) }
    private val chunks = ArrayDeque<ByteArray>()
    private var offset = 0
    var pendingBytes = 0
        private set

    fun offer(pcm: ByteArray): Boolean {
        if (pcm.isEmpty() || pcm.size % 2 != 0 || pcm.size > maxBytes - pendingBytes) return false
        chunks.addLast(pcm.copyOf())
        pendingBytes += pcm.size
        return true
    }

    fun drainOnce(write: (ByteArray, Int, Int) -> Int): Boolean {
        val first = chunks.peekFirst() ?: return true
        val available = first.size - offset
        val count = write(first, offset, available)
        if (count < 0 || count > available || count % 2 != 0) return false
        offset += count
        pendingBytes -= count
        if (offset == first.size) {
            chunks.removeFirst()
            offset = 0
        }
        return true
    }

    fun clear() {
        chunks.clear()
        offset = 0
        pendingBytes = 0
    }
}

/** Only a successful start and release of every resource permit an affirmative handoff. */
internal class MyraReleaseProof {
    private var resourceCount = 0
    private var failed = false
    fun acquired() { resourceCount++ }
    fun released(ok: Boolean) {
        check(resourceCount > 0)
        resourceCount--
        if (!ok) failed = true
    }
    fun complete(): Boolean = resourceCount == 0 && !failed
}
