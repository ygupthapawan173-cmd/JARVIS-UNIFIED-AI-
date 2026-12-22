package com.jarvis.assistant.ui.teams

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*

class TeamRuntimeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private fun views(v:View):List<View> = listOf(v) + if(v is ViewGroup)
        (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun label(v:View,s:String) = views(v).filterIsInstance<TextView>().firstOrNull { it.text.contains(s) }
        ?: error("Missing $s")
    @Test fun navigationAndRoom() {
        ActivityScenario.launch(TeamRoom::class.java).use { scenario ->
            scenario.onActivity { a ->
                val root=a.window.decorView
                label(root,"Video Studio")
                label(root,"Coding").performClick()
                label(root,"Coding Studio")
                val command=TeamRoster.command("జార్విస్, కోడింగ్ టీంతో మీటింగ్ ఆన్ చేయండి")
                assertEquals(TeamRoster.CODE,command)
                TeamRoom.route(a,requireNotNull(command),true)
            }
            instrumentation.waitForIdleSync()
            Thread.sleep(700)
            scenario.onActivity { a ->
                val root=a.window.decorView
                label(root,"Meeting   •   12")
                assertTrue(views(root).filterIsInstance<SeatView>().count {it.width>0 && it.height>0}>=12)
                label(root,"Tap to speak")
                TeamRoom.userSpeaking()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { a ->
                val root=a.window.decorView
                label(root,"Your turn")
                TeamRoom.question("మ్యాక్స్, డీబగ్గింగ్ గురించి చెప్పు")
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { a ->
                val root=a.window.decorView
                label(root,"Max   ·   Coding / Debug")
                label(root,"End").performClick()
                label(root,"Meet everyone").performClick()
                label(root,"Meeting   •   31")
                label(root,"End").performClick()
                label(root,"Video").performClick()
                label(root,"Meet Video team").performClick()
                label(root,"Meeting   •   15")
            }
        }
    }

    @Test fun reelExport() {
        val c=instrumentation.targetContext
        val file=java.io.File(c.cacheDir,"reel-test.mp4")
        val fixture=runCatching { instrumentation.context.assets.open(file.name) }.getOrNull()
        org.junit.Assume.assumeNotNull(fixture)
        requireNotNull(fixture).use { input -> file.outputStream().use { input.copyTo(it) } }
        val shot=Shot(android.net.Uri.fromFile(file),"తెలుగు మాట","Generated",1600L)
        val pcm=kotlinx.coroutines.runBlocking { ReelVoice.read(c,shot.uri,3200L) }
        assertTrue(pcm.size in 85000..105000)
        assertTrue(ReelPlan.levels(pcm).maxOrNull()!!>100)
        val clips=listOf(shot,shot.copy(caption="రెండో సీన్"))
        val overlay=ReelOverlay(clips,pcm,ReelStyle())
        val first=overlay.getBitmap(0).generationId
        assertNotEquals(first,overlay.getBitmap(1100000).generationId)
        val uri=kotlinx.coroutines.runBlocking { ReelEngine.export(c,clips,pcm,false,ReelStyle(brand="@test")) }
        try {
            val metadata=android.media.MediaMetadataRetriever()
            try {
                metadata.setDataSource(c,uri)
                assertTrue(ReelEngine.length(c,uri) in 2800L..3650L)
                assertNotNull(metadata.getFrameAtTime(2400000L,android.media.MediaMetadataRetriever.OPTION_CLOSEST))
            }finally{metadata.release()}
        } finally { c.contentResolver.delete(uri,null,null);file.delete() }
    }

    @Test fun photoMotionWithoutGemini(){
        val c=instrumentation.targetContext
        val photo=kotlinx.coroutines.runBlocking { ReelEngine.cards(c,3) }.first().copy(caption="హనుమంతుడు",ms=1800L)
        val file=java.io.File(requireNotNull(photo.uri.path))
        val uri=kotlinx.coroutines.runBlocking { ReelEngine.export(c,listOf(photo,photo.copy(caption="తెలుగు")),null,true) }
        try {assertTrue(ReelEngine.length(c,uri) in 3200L..4100L)}
        finally { c.contentResolver.delete(uri,null,null);file.delete() }
    }

    @Test fun renderJob(){
        val c=instrumentation.targetContext
        ActivityScenario.launch(VideoStudio::class.java).use {
            val shot=kotlinx.coroutines.runBlocking { ReelEngine.cards(c,3) }.first().copy(ms=1800L,motion=3,startX=1f,endX=-1f,caption="Scene")
            val uri=kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(120000L) {
                ReelWorker.submit(c,listOf(shot),null,true,ReelStyle(fade=true,grade=1))
            }}
            try {assertTrue(ReelEngine.length(c,uri) in 1500L..2150L)}
            finally{ c.contentResolver.delete(uri,null,null);java.io.File(requireNotNull(shot.uri.path)).delete() }
        }
    }
    @Test fun movingStockSurvivesExport(){
        val c=instrumentation.targetContext
        val file=java.io.File(c.cacheDir,"moving.webm")
        val fixture=runCatching { instrumentation.context.assets.open(file.name) }.getOrNull()
        org.junit.Assume.assumeNotNull(fixture)
        requireNotNull(fixture).use { input -> file.outputStream().use { input.copyTo(it) } }
        try {
            val uri=android.net.Uri.fromFile(file)
            val ms=ReelEngine.length(c,uri,30000L)
            assertTrue(ms in 7900L..8200L)
            val saved=kotlinx.coroutines.runBlocking { ReelEngine.export(c,listOf(Shot(uri,"","Test",ms)),null,false) }
            try {
                assertTrue(ReelEngine.length(c,saved,30000L) in 7700L..8300L)
                val reader=android.media.MediaMetadataRetriever()
                try {
                    reader.setDataSource(c,saved)
                    val first=requireNotNull(reader.getFrameAtTime(400000L,3))
                    val last=requireNotNull(reader.getFrameAtTime(7500000L,3))
                    assertFalse(first.sameAs(last))
                } finally { reader.release() }
            } finally { c.contentResolver.delete(saved,null,null) }
        } finally { file.delete() }
    }

    @Test fun emptyTimelineStartsCreationAndVoiceWaitsForConsent(){
        ActivityScenario.launch(VideoStudio::class.java).use { scenario ->
            scenario.onActivity { a ->
                val root=a.window.decorView
                val prompt=views(root).filterIsInstance<android.widget.EditText>().first()
                prompt.setText("Cinematic Indian temple on a mountain, golden sunrise, moving clouds, slow camera movement.")
                label(root,"Create video").performClick()
                assertTrue(label(root,"Not started • Choose AI").isShown)
                assertFalse(views(root).filterIsInstance<TextView>().any { it.text.contains("Choose clips first") })
            }
        }
        ActivityScenario.launch(VideoStudio::class.java).use { scenario ->
            scenario.onActivity { a ->
                assertTrue(VideoStudio.voice(a,"Jarvis, generate an AI video of mountain temple"))
                val root=a.window.decorView
                assertTrue(label(root,"Not started • Confirm to send").isShown)
                assertFalse(views(root).filterIsInstance<android.widget.ProgressBar>().any{it.isShown})
            }
        }
    }

    @Test fun editorLoads() {
        ActivityScenario.launch(VideoStudio::class.java).use { scenario ->
            scenario.onActivity { a ->
                val root=a.window.decorView
                label(root,"Scenes").performClick()
                assertTrue(label(root,"Beat sync").isShown)
                label(root,"AI Studio").performClick()
                assertTrue(label(root,"Camera path").isShown)
                assertTrue(label(root,"Generate shot").isShown)
                label(root,"Director").performClick()
                assertTrue(label(root,"Create Telugu reel").isShown)
                assertTrue(label(root,"AI shot • Wan").isShown)
                label(root,"Find open clips")
                label(root,"Create video")
                label(root,"Replace")
                label(root,"Create Telugu reel")
                label(root,"My voice")
                label(root,"Style").performClick()
            }
        }
    }
}
