package com.jarvis.assistant.ui.teams

import android.media.MediaMetadataRetriever as Reader
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReelLimitsTest {
    @Test fun threeMinutes()=checkExport(180,false)
    @Test fun ultraHD(){
        val codec=ReelEngine.uhdCodec()
        android.util.Log.i("ReelLimits","4K encoder: "+(codec ?: "unsupported"))
        org.junit.Assume.assumeTrue("No supported UHD encoder",codec!=null)
        checkExport(3,true)
    }
    @Test fun deviceFormat(){
        val codec=ReelEngine.uhdCodec()
        if(codec!=null) assertTrue(codec in setOf("video/hevc","video/avc"))
        else {
            val c=InstrumentationRegistry.getInstrumentation().targetContext
            val error=runCatching { runBlocking { ReelEngine.export(c,emptyList(),null,false,ReelStyle(uhd=true)) } }.exceptionOrNull()
            assertTrue(error?.message?.contains("4K encoder unavailable")==true)
        }
    }
    private fun checkExport(seconds:Int,uhd:Boolean) {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val cards=runBlocking { ReelEngine.cards(c,seconds) }.mapIndexed { i,shot->
            shot.copy(ms=minOf(6000L,seconds*1000L),caption="తెలుగు సీన్ "+(i+1))
        }
        try {
            val uri=runBlocking { ReelEngine.export(c,cards,null,true,ReelStyle(uhd=uhd)) }
            val r=Reader()
            try {
                r.setDataSource(c,uri)
                fun value(k:Int)=requireNotNull(r.extractMetadata(k)).toInt()
                val duration=value(Reader.METADATA_KEY_DURATION)
                val w=value(Reader.METADATA_KEY_VIDEO_WIDTH)
                val h=value(Reader.METADATA_KEY_VIDEO_HEIGHT)
                android.util.Log.i("ReelLimits","MP4 verified: "+w+"x"+h+" durationMs="+duration)
                assertEquals(if(uhd)3840 else 1920,maxOf(w,h))
                assertEquals(if(uhd)2160 else 1080,minOf(w,h))
                assertTrue(kotlin.math.abs(duration-seconds*1000)<650)
                assertNotNull(r.getScaledFrameAtTime(seconds*1000000L-500000,Reader.OPTION_CLOSEST,160,280))
            } finally { r.release(); c.contentResolver.delete(uri,null,null) }
        }finally{ cards.forEach { java.io.File(requireNotNull(it.uri.path)).delete() } }
    }
}