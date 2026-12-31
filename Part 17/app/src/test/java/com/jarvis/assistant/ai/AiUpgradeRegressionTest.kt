package com.jarvis.assistant.ai

import com.jarvis.assistant.ai.GoalEngine.GoalStep
import com.jarvis.assistant.ai.GoalEngine.Status
import com.jarvis.assistant.ai.GoalEngine.StepStatus
import com.jarvis.assistant.data.memory.KnowledgeGraph
import com.jarvis.assistant.data.memory.MemoryRank
import com.jarvis.assistant.google.GooglePolicy
import com.jarvis.assistant.pro.OfflineAssistant
import com.jarvis.assistant.pro.SelfToolArchitect
import com.jarvis.assistant.pro.TeluguCommands
import com.jarvis.assistant.pro.VoiceBuild
import com.jarvis.assistant.vision.ScreenCopilot
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AiUpgradeRegressionTest {
    private fun plan(raw: String, background: Boolean = false) = GoalEngine.checkedPlan(raw, 5, background)
    private val read = GoalStep(1,"read","web_search")

    @Test fun allStepsMustFinish() {
        val ok = read.copy(status = StepStatus.COMPLETED)
        val failed = read.copy(status = StepStatus.FAILED)
        val skipped = read.copy(status = StepStatus.SKIPPED)
        assertEquals(Status.FAILED,GoalEngine.outcome(listOf(skipped,failed)))
        assertEquals(Status.PARTIAL,GoalEngine.outcome(listOf(ok,failed)))
        assertEquals(Status.PARTIAL,GoalEngine.outcome(listOf(skipped,ok)))
        assertEquals(Status.COMPLETED,GoalEngine.outcome(listOf(ok,ok.copy(status = StepStatus.RECOVERED))))
        assertEquals(Status.FAILED,GoalEngine.outcome(emptyList()))
    }

    @Test fun dependenciesPreventRacesAndSkipDependentSteps() {
        val parsed = plan("""[{"tool":"web_search","args":{"query":"a"}},{"tool":"web_search","args":{"query":"b"},"dependsOn":[]},{"tool":"reason","dependsOn":[1,2]}]""")
        assertEquals(listOf(0,1),GoalEngine.nextBatch(parsed))
        val failed = listOf(parsed[0].copy(status = StepStatus.FAILED),parsed[1].copy(status = StepStatus.COMPLETED))
        assertTrue(GoalEngine.blocked(parsed[2],failed))
        val serial = plan("""[{"tool":"daily_briefing"},{"tool":"expense_tracker"}]""")
        assertEquals(listOf(0),GoalEngine.nextBatch(serial))
        assertTrue(plan("""[{"tool":"reason","dependsOn":[1]}]""").isEmpty())
        assertTrue(plan("""[{"tool":"reason","dependsOn":[-1]}]""").isEmpty())
    }

    @Test fun malformedPlansAndHiddenWritesStopBeforeDispatch() {
        assertTrue(plan("no plan").isEmpty())
        assertTrue(plan("""[{"tool":"run_goal"}]""").isEmpty())
        assertTrue(plan("""[{"tool":"expense_tracker","args":{"action":"add"}}]""").isEmpty())
        val write = """{"tool":"productivity_add","args":{"type":"todo","text":"Call"}}"""
        assertTrue(plan("[$write,$write]").isEmpty())
        val reminder = """{"tool":"schedule_reminder","args":{"text":"Call","minutes_from_now":15}}"""
        assertTrue(plan("[$reminder,$reminder]").isEmpty())
        assertEquals(2,plan("[$reminder," + reminder.replace("15","30") + "]").size)
        val single = plan("[$write]").single()
        assertTrue(single.requiresApproval)
        assertEquals("todo",JSONObject(single.argsJson).getString("kind"))
        assertTrue(plan("""[{"tool":"gmail_search"}]""").single().requiresApproval)
    }

    @Test fun backgroundCannotRepeatDeviceOrPrivateActions() {
        for (tool in listOf("screen_copilot","schedule_reminder","productivity_add","daily_briefing","gmail_search","war_room","code_run_js"))
            assertTrue(plan("""[{"tool":"$tool"}]""",true).isEmpty())
        assertEquals(2,plan("""[{"tool":"web_search","args":{"query":"weather"}},{"tool":"reason"}]""",true).size)
        val job = JSONObject().put("started",100L).put("state","RUNNING")
        assertTrue(GoalWork.active(job,200L))
        assertFalse(GoalWork.active(job,99L))
        assertFalse(GoalWork.active(job,90_000_000L))
        assertFalse(GoalWork.active(job.put("state","COMPLETED"),200L))
    }

    @Test fun speechSelectionAndPauses() {
        assertTrue(TeluguCommands.preferred("Telugu","en"))
        assertTrue(TeluguCommands.preferred("Auto","te"))
        assertFalse(TeluguCommands.preferred("English","te"))
        assertTrue(TeluguCommands.pauseMs(true,35,false) > TeluguCommands.pauseMs(false,35,false))
        assertTrue(TeluguCommands.pauseMs(false,10,false) < 450)
        assertEquals(520L,TeluguCommands.pauseMs(true,10,true))
    }

    @Test fun offlineTeluguCommandsRespectNegationAndTimerLimits() {
        assertEquals("torch off",TeluguCommands.parse("అల్ట్రాన్ టార్చ్ ఆఫ్ చెయ్"))
        assertEquals("timer 5 minutes",TeluguCommands.parse("ఐదు నిమిషాల టైమర్ పెట్టు"))
        assertEquals("battery",TeluguCommands.parse("బ్యాటరీ ఎంత ఉంది?"))
        assertEquals("open camera",TeluguCommands.parse("కెమెరా ఓపెన్ చేయి"))
        assertNull(TeluguCommands.parse("టార్చ్ ఆన్ చేయకు"))
        assertNull(TeluguCommands.parse("0 నిమిషాల టైమర్ పెట్టు"))
        assertNull(TeluguCommands.parse("50000 నిమిషాల టైమర్ పెట్టు"))
        assertEquals(false, OfflineAssistant.wantsEnabled("turn off the flashlight"))
        assertEquals(true, OfflineAssistant.wantsEnabled("turn on the flashlight"))
        assertEquals(false, OfflineAssistant.wantsEnabled("torch off"))
        assertNull(OfflineAssistant.wantsEnabled("don't turn on the flashlight"))
        assertEquals(false, OfflineAssistant.wantsEnabled("turn off driving mode"))
    }

    @Test fun startedWriteIsNotRunAgain() {
        val write = GoalStep(1, "save", "productivity_add")
        val started = JSONObject().put("started0", true)
        assertEquals(StepStatus.FAILED, GoalEngine.resumeStep(write, started, 0).status)
        val done = GoalEngine.resumeStep(write, JSONObject().put("step0", "saved"), 0)
        assertEquals(StepStatus.COMPLETED, done.status)
        val search = GoalStep(1, "look", "web_search")
        assertEquals(StepStatus.PENDING, GoalEngine.resumeStep(search, started, 0).status)
    }

    @Test fun staleFactsAndUnrelatedSearchDoNotLeakIntoContext() {
        val recent = KnowledgeGraph.extractTriples("నా ఇష్టమైన రంగు నీలం",200L)
        val old = KnowledgeGraph.extractTriples("నా ఇష్టమైన రంగు ఎరుపు",100L)
        val merged = KnowledgeGraph.mergeEdges(recent,old)
        assertEquals("నీలం",KnowledgeGraph.searchEdges(merged,"నా రంగు ఏంటి").single().obj)
        assertTrue(KnowledgeGraph.searchEdges(merged,"weather").isEmpty())
        assertTrue(KnowledgeGraph.extractTriples("Remember password is invalid").isEmpty())
        assertEquals("పుట్టినరోజు రేపు",MemoryRank.semanticSelect("పుట్టినరోజు",listOf("unrelated","పుట్టినరోజు రేపు"),1,false).single())
        assertTrue(MemoryRank.semanticSelect("ఇల్లు", listOf("unrelated"), 1,false).isEmpty())
    }

    @Test fun unknownScreenCommandsAreNeverDone() {
        for (raw in listOf("done","{}","""{"action":"mystery"}""","""{"action":"tap_xy","x":10}""",
                """{"action":"tap_xy","x":-5,"y":50}""")) {
            assertEquals(ScreenCopilot.ActionType.FAIL,ScreenCopilot.parseDecisionJson(raw).action)
        }
        assertTrue(ScreenCopilot.restrictedPackage("com.example.bank"))
        assertFalse(ScreenCopilot.restrictedPackage("com.example.reader"))
        assertTrue(ScreenCopilot.risky("డబ్బు పంపండి"))
        assertTrue(ScreenCopilot.isSensitiveAction(ScreenCopilot.CopilotDecision(ScreenCopilot.ActionType.TAP_XY)))
        assertFalse(ScreenCopilot.risky("Read next page"))
    }

    @Test fun generatedToolExercisesRealRequestBuilder() {
        val sample = """{"jva":1,"id":"sample","name":"sample","category":"tools","tools":[{"name":"city","description":"Lookup","url":"https://example.org/{{place}}","params":{"place":"string"},"required":["place"]}]}"""
        assertTrue(SelfToolArchitect.validateAndPrepare(sample).valid)
        assertFalse(SelfToolArchitect.validateAndPrepare(sample.replace("""["place"]""","""["other"]""")).valid)
        assertFalse(SelfToolArchitect.validateAndPrepare("""{"name":"App","id":"app","category":"apps","html":"broken"}""").valid)
    }

    @Test fun routingHonorsHealthCooldownAndTimeBudget() {
        val health = ProviderHealth()
        val chain = listOf(AiProvider.GEMINI,AiProvider.GROQ)
        health.record(chain[0],2000,true,0)
        health.record(chain[1],100,true,0)
        assertEquals(chain[1],health.order(chain,true,500).first())
        assertEquals(chain[0],health.order(chain,false,500).first())
        health.record(chain[0],100,false,1000)
        assertEquals(listOf(chain[1]),health.order(chain,false,1100))
        assertEquals(chain,health.order(chain,false,8000))
        assertEquals(8000L,ProviderHealth.slice(12000,true))
        assertTrue(ProviderHealth.budget(true,false,false) < ProviderHealth.budget(false,true,true))
    }

    @Test fun readAccessAndAuthAreDifferentFromDispatchRights() {
        assertTrue(ConnectorHealth.label(403).contains("permissions"))
        assertTrue(ConnectorHealth.label(401).contains("Sign in"))
        assertTrue(ConnectorHealth.label(200).contains("Read"))
        assertTrue(GooglePolicy.needsConfirm("gmail_untrash"))
    }

    @Test fun voiceTestOnlyNeverAuthorizesPublishing() {
        assertFalse(VoiceBuild.releaseRequested("test only, do not push to main"))
        assertFalse(VoiceBuild.releaseRequested("upgrade the settings"))
        assertTrue(VoiceBuild.releaseRequested("fix this and push to main"))
        assertTrue(VoiceBuild.releaseRequested("ఫిక్స్ చేసి పుష్ చేయి"))
        assertFalse(VoiceBuild.releaseRequested("పుష్ చేయకు"))
        assertTrue(VoiceBuild.pollDelay(1000) < VoiceBuild.pollDelay(700000))
    }
}
