package com.jarvis.assistant.ui.teams

import org.junit.Assert.*
import org.junit.Test

class ReelPlanTest {
    @Test fun spokenTemple(){
        for(s in listOf("జార్విస్, ఇండియన్ టెంపుల్ మీద పదిహేను సెకన్ల వీడియో తయారు చేయి.",
            "ఇండియన్ టెంపుల్ 15 సెకండ్స్ వీడియో జెనరేట్ చేయి","ఇండియన్ టెంపుల్ మీద 15 సెకన్స్ వీడియో క్రియేట్ చెయ్")){
            val order=requireNotNull(ReelPlan.parse(ReelPlan.clean(s))) {s}
            assertEquals(15,order.seconds)
            assertEquals(listOf("temple India"),ReelPlan.footageTerms(order.topic))
        }
        assertTrue(ReelPlan.local("Jarvis generate an AI video of mountain temple"))
        assertFalse(ReelPlan.local("ఇండియన్ టెంపుల్ వీడియో ఎలా జనరేట్ చేయాలి"))
        assertFalse(ReelPlan.local("ఇండియన్ టెంపుల్ వీడియో జనరేట్ చేయొద్దు"))
    }
    @Test fun directorKeepsTheMainSubject(){
        assertTrue(ReelPlan.cinematic("Cinematic Indian temple on a mountain"))
        assertTrue(ReelPlan.cinematic("కొండ మీద గుడి, కదిలే మేఘాలు"))
        assertFalse(ReelPlan.cinematic("Tirupati temple"))
        assertEquals(listOf("mountain temple India","temple India"),ReelPlan.footageTerms(
            "Cinematic Indian temple on a mountain, golden sunrise, moving clouds, slow camera movement."))
        assertEquals(listOf("mountain temple India","temple India"),ReelPlan.footageTerms("కొండ మీద గుడి, సూర్యోదయం"))
        assertEquals(listOf("red panda"),ReelPlan.footageTerms("Cinematic red panda, moving clouds"))
        assertEquals(listOf("golden gate bridge"),ReelPlan.footageTerms("Golden Gate Bridge"))
    }
    @Test fun teluguAndEnglishOrders(){
        assertEquals(ReelPlan.Order("హనుమంతుడి",30),ReelPlan.parse("హనుమంతుడి మీద 30 సెకండ్ల తెలుగు రీల్ తయారు చేయి"))
        assertEquals(ReelPlan.Order("rain",15),ReelPlan.parse("create a 15-second Telugu reel about rain"))
        assertNull(ReelPlan.parse("నగరం మీద రీల్ చేయొద్దు"))
        assertEquals(180,ReelPlan.parse("create a 180 second reel about rain")?.seconds)
        assertNull(ReelPlan.parse("create a 181 second reel about rain"))
        assertEquals(180000L,ReelPlan.cuts(List(30){6000L},180000L).sum())
    }
    @Test fun routeLocalReelsBeforeWebTools(){
        assertTrue(ReelPlan.local("హే జార్విస్, వీడియో స్టూ డియో ఓపెన్ చెయ్"))
        assertTrue(ReelPlan.local("Jarvis open video studio"))
        assertTrue(ReelPlan.local("జార్విస్, హనుమంతుడి మీద 30 సెకండ్స్ తెలుగు రీ ల్ తయా రు చే యి."))
        assertTrue(ReelPlan.local("జార్విస్ నది మీద 15 seconds Telugu reel create చేయి"))
        assertTrue(ReelPlan.local("Hey Jarvis, create a 15-second Telugu reel about rain"))
    }
    @Test fun leaveSearchQuestionsAndNegativeRequestsAlone(){
        listOf("గూగుల్ లో రీల్స్ వెతుకు","హనుమంతుడి మీద రీల్ తయారు చేయొద్దు",
            "వీడియో స్టూడియో ఓపెన్ చేయాలా?", "search Google for reels about rain",
            "open Google", "google how to create a reel about rain", "open Instagram reels",
            "వీడియో టీమ్ మీటింగ్ ఓపెన్ చేయి").forEach { assertFalse(it,ReelPlan.local(it)) }
    }
    @Test fun doNotLetToolArgumentsAuthorizeFlow(){
        val raw="జార్విస్ హనుమంతుడి మీద ముప్పై సెకండ్ల తెలుగు వీడియో తయారు చేయి"
        assertTrue(ReelPlan.local(raw))
        assertTrue(ReelPlan.local("నాకు ఒక వీడియో క్రియేట్ చేయి"))
        assertTrue(ReelPlan.local("generate a video of waterfalls"))
        assertTrue(ReelPlan.local("rain meeda reel create chey"))
        for(target in listOf("Google Flow","https://flow.google.com","https://labs.google/fx/tools/flow",
                """{"app_name":"Flow"}""","""{"urls":["https:\/\/labs.google\/fx\/tools\/flow"]}""")){
            assertTrue(target,ReelPlan.blockFlow(raw,target))
            assertTrue(ReelPlan.blockFlow("",target))
            assertFalse(ReelPlan.blockFlow("open Google Flow",target))
            assertFalse(ReelPlan.blockFlow("గూగుల్ ఫ్లో ఓపెన్ చేయి",target))
        }
        assertFalse(ReelPlan.blockFlow(raw,"river flow in India"))
        assertFalse(ReelPlan.local("open Google Flow"))
        assertFalse(ReelPlan.local("play video on youtube"))
    }
    @Test fun wanOutputMustBelongToSelectedSpace(){
        val base=WanStudio.WAN
        val url=base+"/gradio_api/file=/tmp/scene.mp4"
        val result=org.json.JSONArray().put(org.json.JSONObject().put("video",org.json.JSONObject().put("url",url)))
        assertEquals(url,WanStudio.resultUrl(base,result))
        for(bad in listOf("https://example.org/gradio_api/file=x",base+"/other",base+":8443/file=x")){
            assertTrue(runCatching{WanStudio.resultUrl(base,org.json.JSONArray().put(org.json.JSONObject().put("url",bad)))}.isFailure)
        }
    }
    @Test fun parseSafeStoryboard(){
        val text="""{"scenes":[{"caption":"ఉదయపు వెలుగు","search":"morning sky","camera":"pan"}]}"""
        assertEquals(3,ReelPlan.storyboard(text).single().move)
        val part=org.json.JSONObject().put("text",text)
        val content=org.json.JSONObject().put("parts",org.json.JSONArray().put(part))
        val candidate=org.json.JSONObject().put("content",content)
        val reply=org.json.JSONObject().put("candidates",org.json.JSONArray().put(candidate))
        assertEquals("ఉదయపు వెలుగు",ReelEngine.readBoard(reply).single().line)
        assertTrue(runCatching{ReelPlan.storyboard(text.replace("morning sky","https://example.org"))}.isFailure)
        assertTrue(runCatching{ReelPlan.storyboard("""{"scenes":[]}""")}.isFailure)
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