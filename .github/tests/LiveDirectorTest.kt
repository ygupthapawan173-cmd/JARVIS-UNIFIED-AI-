package com.jarvis.assistant.ui.teams

import android.media.MediaMetadataRetriever
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LiveDirectorTest {
    private fun labels(v:View):List<String> = when(v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { labels(v.getChildAt(it)) }
        else -> emptyList()
    }
    @Test fun templeVoiceToMp4() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val prefs=c.getSharedPreferences("reel_jobs",0)
        val previous=prefs.getString("last",null)
        ActivityScenario.launch(VideoStudio::class.java).use { scenario ->
            scenario.onActivity { a ->
                assertTrue(VideoStudio.voice(a,"జార్విస్, ఇండియన్ టెంపుల్ మీద పదిహేను సెకన్ల వీడియో తయారు చేయి."))
            }
            var last=""
            for(i in 1..210){
                Thread.sleep(1000)
                scenario.onActivity { a ->
                    val status=labels(a.window.decorView).firstOrNull {
                        it.startsWith("Searching") || it.startsWith("Checking") || it.startsWith("Downloading") ||
                        it.startsWith("Commons") || it.startsWith("Rendering") || it.startsWith("Preparing") ||
                        it.startsWith("Stopped") || it.startsWith("Only ") || it.startsWith("Saved")
                    }.orEmpty()
                    if(status!=last) { println("DIRECTOR: "+status.take(160));last=status }
                }
                if(last.startsWith("Stopped") || last.startsWith("Only ")) fail(last)
                val id=prefs.getString("last",null)
                if(id==null || id==previous) continue
                val info=androidx.work.WorkManager.getInstance(c).getWorkInfoById(java.util.UUID.fromString(id)).get() ?: continue
                if(!info.state.isFinished) continue
                val uri=android.net.Uri.parse(requireNotNull(info.outputData.getString("uri")){info.outputData.getString("reason") ?: "Export failed"})
                val r=MediaMetadataRetriever()
                try {
                    r.setDataSource(c,uri)
                    val ms=r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                    assertTrue("duration "+ms,ms in 14350L..15650L)
                    val f=requireNotNull(r.getFrameAtTime(500000,3))
                    val g=requireNotNull(r.getFrameAtTime(14000000,3))
                    assertFalse(f.sameAs(g))
                    println("DIRECTOR: MP4 verified "+ms+" ms, distinct frames, "+f.width+"x"+f.height)
                } finally { r.release(); c.contentResolver.delete(uri,null,null) }
                return
            }
            fail("Director timed out: "+last)
        }
    }
}
