package com.jarvis.assistant.ui.teams

import org.junit.Assert.*
import org.junit.Test

class ReelPlanTest {
    @Test fun teluguAndEnglishOrders(){
        assertEquals(ReelPlan.Order("హనుమంతుడి",30),ReelPlan.parse("హనుమంతుడి మీద 30 సెకండ్ల తెలుగు రీల్ తయారు చేయి"))
        assertEquals(ReelPlan.Order("rain",15),ReelPlan.parse("create a 15-second Telugu reel about rain"))
        assertNull(ReelPlan.parse("నగరం మీద రీల్ చేయొద్దు"))
        assertNull(ReelPlan.parse("create a 90 second reel about rain"))
    }
    @Test fun teluguWordsSurvive(){
        val sentence="ఈ రోజు మనం రీల్స్ తయారు చేద్దాం"
        val cues=ReelPlan.words(sentence,0,3000,emptyList())
        assertEquals(sentence,cues.joinToString(" "){it.text})
        assertEquals(6,cues.size)
        assertEquals(3000L,cues.last().end)
    }
    @Test fun excludePauses(){
        val levels=List(100){ if(it in 10..29 || it in 70..89) 400 else 0 }
        val cues=ReelPlan.words("మనం మనం",0,2000,levels)
        assertEquals(listOf(200L,1400L),cues.map{it.start})
        assertEquals(listOf(600L,1800L),cues.map{it.end})
    }
    @Test fun exactCuts(){
        val clips=listOf(2000L,5900L,4400L,6000L,6000L,6000L,3500L,6000L)
        for(ms in 3000L..36000L step 1000L) {
            val cuts=ReelPlan.cuts(clips,ms)
            assertEquals(ms,cuts.sum())
            assertTrue(cuts.indices.all {cuts[it] in 1500L..clips[it]})
        }
        assertTrue(runCatching { ReelPlan.cuts(clips,45000) }.isFailure)
    }
}