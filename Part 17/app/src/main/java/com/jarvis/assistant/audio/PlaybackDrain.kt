package com.jarvis.assistant.audio

/** Tracks accepted PCM frames versus hardware playback head, including unsigned 32-bit wrap. */
internal class PlaybackDrain {
    private var written=0L
    private var played=0L
    private var previous=0L
    @Synchronized fun reset(head:Int=0) {
        written=0; played=0; previous=head.toLong() and 0xffffffffL
    }
    @Synchronized fun accepted(bytes:Int) { if(bytes>0) written+=bytes/2 }
    @Synchronized fun pending(head:Int):Boolean {
        val current=head.toLong() and 0xffffffffL
        played+= (current-previous) and 0xffffffffL
        previous=current
        return played<written
    }
}
