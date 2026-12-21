package com.jarvis.assistant.ui.teams

import android.content.Context
import android.media.*
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import kotlinx.coroutines.*

/** Decode a user-selected recording locally into the same format as Live narration. */
internal object ReelVoice {
    suspend fun read(context:Context,uri:Uri,maxMs:Long):ByteArray=withContext(Dispatchers.IO) {
        require(maxMs in 1L..180000L)
        val source=MediaExtractor()
        try {
            source.setDataSource(context,uri,null)
            val index=(0 until source.trackCount).firstOrNull {
                source.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/")==true
            } ?: error("Select a recording with audio")
            source.selectTrack(index)
            val format=source.getTrackFormat(index)
            val decoder=MediaCodec.createDecoderByType(requireNotNull(format.getString(MediaFormat.KEY_MIME)))
            try {
                decoder.configure(format,null,null,0)
                decoder.start()
                val result=ByteArrayOutputStream()
                val info=MediaCodec.BufferInfo()
                var eof=false
                var phase=0
                val deadline=android.os.SystemClock.elapsedRealtime()+30000
                while(true) {
                    ensureActive()
                    check(android.os.SystemClock.elapsedRealtime()<deadline){"Audio decode timed out"}
                    val input=if(eof) -1 else decoder.dequeueInputBuffer(5000)
                    if(input>=0) {
                        val size=source.readSampleData(requireNotNull(decoder.getInputBuffer(input)),0)
                        if(size<0) {
                            decoder.queueInputBuffer(input,0,0,0L,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eof=true
                        } else {
                            decoder.queueInputBuffer(input,0,size,source.sampleTime,0)
                            source.advance()
                        }
                    }
                    val output=decoder.dequeueOutputBuffer(info,5000)
                    if(output<0) continue
                    try {
                        if(info.size>0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                            val fmt=decoder.getOutputFormat(output)
                            val channels=fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            val rate=fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            require(channels in 1..2 && rate in 8000..96000){"Choose mono or stereo audio"}
                            require(!fmt.containsKey(MediaFormat.KEY_PCM_ENCODING) ||
                                fmt.getInteger(MediaFormat.KEY_PCM_ENCODING)==AudioFormat.ENCODING_PCM_16BIT){"Use 16-bit audio"}
                            val data=requireNotNull(decoder.getOutputBuffer(output)).order(ByteOrder.LITTLE_ENDIAN)
                            while(data.remaining()>=2*channels) {
                                var sample=data.short.toInt()
                                if(channels==2) sample=(sample+data.short.toInt())/2
                                phase+=24000
                                while(phase>=rate){
                                    phase-=rate
                                    require(result.size()<maxMs*48){"Recording exceeds reel • add clips or shorten audio"}
                                    result.write(sample and 255)
                                    result.write((sample shr 8) and 255)
                                }
                            }
                        }
                    } finally {decoder.releaseOutputBuffer(output,false)}
                    if((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0) break
                }
                require(result.size()>=4800){"Recording too short"}
                result.toByteArray()
            } finally {decoder.release()}
        } finally {source.release()}
    }
}