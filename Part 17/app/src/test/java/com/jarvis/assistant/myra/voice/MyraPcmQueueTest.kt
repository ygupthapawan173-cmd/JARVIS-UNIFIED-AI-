package com.jarvis.assistant.myra.voice

import org.junit.Test

class MyraPcmQueueTest {
    @Test fun emptyQueueDoesNotWrite() {
        val q = MyraPcmQueue(8)
        check(q.drainOnce { _, _, _ -> error("unexpected write") })
    }
    @Test fun rejectsInvalidFramesAndOverflow() {
        val q = MyraPcmQueue(8)
        check(!q.offer(byteArrayOf()))
        check(!q.offer(byteArrayOf(1)))
        check(q.offer(ByteArray(8)))
        check(!q.offer(ByteArray(2)))
        check(q.pendingBytes == 8)
    }
    @Test fun partialWritesPreserveOrder() {
        val q = MyraPcmQueue(8)
        check(q.offer(byteArrayOf(1, 2, 3, 4)))
        check(q.offer(byteArrayOf(5, 6)))
        check(q.drainOnce { b, o, n -> check(b[o] == 1.toByte() && n == 4); 2 })
        check(q.pendingBytes == 4)
        check(q.drainOnce { b, o, n -> check(b[o] == 3.toByte() && n == 2); 2 })
        check(q.drainOnce { b, o, n -> check(b[o] == 5.toByte() && n == 2); 2 })
        check(q.pendingBytes == 0)
    }
    @Test fun nonblockingZeroKeepsSamples() {
        val q = MyraPcmQueue(8)
        check(q.offer(ByteArray(4)))
        check(q.drainOnce { _, _, _ -> 0 })
        check(q.pendingBytes == 4)
    }
    @Test fun invalidWritesNeverAdvance() {
        val q = MyraPcmQueue(8)
        check(q.offer(ByteArray(4)))
        for (n in listOf(-1, 1, 6)) check(!q.drainOnce { _, _, _ -> n })
        check(q.pendingBytes == 4)
    }
    @Test fun queueOwnsCopy() {
        val q = MyraPcmQueue(8)
        val b = byteArrayOf(1, 2)
        check(q.offer(b))
        b[0] = 9
        check(q.drainOnce { bytes, o, n -> check(bytes[o] == 1.toByte()); n })
    }
    @Test fun interruptionClearsPartialFrames() {
        val q = MyraPcmQueue(8)
        check(q.offer(ByteArray(4)))
        check(q.drainOnce { _, _, _ -> 2 })
        q.clear()
        check(q.pendingBytes == 0)
        check(q.offer(byteArrayOf(7, 8)))
        check(q.drainOnce { b, o, n -> check(o == 0 && b[0] == 7.toByte()); n })
    }
    @Test fun releaseRequiresEveryResource() {
        val r = MyraReleaseProof()
        r.acquired(); r.acquired()
        check(!r.complete())
        r.released(true)
        check(!r.complete())
        r.released(true)
        check(r.complete())
    }
    @Test fun failedReleaseBlocksHandoff() {
        val r = MyraReleaseProof()
        r.acquired(); r.acquired()
        r.released(false); r.released(true)
        check(!r.complete())
    }
}
