package com.jarvis.assistant.ui.teams

internal class MeetingOnset {
    private val frames = ArrayDeque<ByteArray>()
    private var count = 0
    fun reset() { count=0; frames.clear() }
    fun push(chunk:ByteArray, rms:Float, hz:Float, floor:Float, output:Float, aec:Boolean): List<ByteArray>? {
        if (chunk.isEmpty()) { reset(); return null }
        if (frames.size == 12) frames.removeFirst()
        frames.addLast(chunk)
        val threshold=maxOf(if(aec) .135f else .22f, floor*3f, output*(if(aec) .3f else .58f))
        count=if(rms>=threshold && hz in 85f..3200f) count+1 else 0
        if(count < (if(aec) 5 else 8)) return null
        return frames.toList().also { reset() }
    }
}
