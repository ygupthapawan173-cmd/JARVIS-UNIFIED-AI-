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

    @Test fun editorLoads() {
        ActivityScenario.launch(VideoStudio::class.java).use { scenario ->
            scenario.onActivity { a ->
                val root=a.window.decorView
                label(root,"Find open clips")
                label(root,"Export MP4")
                label(root,"Replace")
            }
        }
    }
}
