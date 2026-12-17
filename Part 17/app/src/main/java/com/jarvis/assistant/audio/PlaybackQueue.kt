package com.jarvis.assistant.audio

/** Serialized by the player's track lock. A flush invalidates even an already dequeued block. */
internal class PlaybackQueue {
    class Block(val pcm: ByteArray, val epoch: Long)
    private var epoch = 0L
    private val blocks = ArrayDeque<Block>()
    private val recent = ArrayDeque<ByteArray>()

    fun beginTurn() = recent.clear()

    fun offer(pcm: ByteArray) {
        // Match only byte-exact speech packets. Silent padding and short frames keep their timing.
        if (pcm.size >= 1920 && pcm.indices.step(2).any { i ->
                val sample = (pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 255)
                sample !in -256..256
            }) {
            if (recent.any { it.contentEquals(pcm) }) return
            if (recent.size >= 12) recent.removeFirst()
            recent.addLast(pcm)
        }
        blocks.addLast(Block(pcm, epoch))
    }

    fun poll(): Block? = blocks.removeFirstOrNull()
    fun isCurrent(block: Block): Boolean = epoch == block.epoch
    fun isEmpty(): Boolean = blocks.isEmpty()
    fun clear() {
        epoch++
        blocks.clear()
        recent.clear()
    }
}
