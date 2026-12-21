package com.jarvis.assistant.ui.teams

import org.junit.Assert.*
import org.junit.Test

class TeamRosterTest {
    @Test fun distinctSeatsAcrossTeams() {
        val all = TeamRoster.seats(TeamRoster.ALL)
        assertEquals(31, all.map { it.key }.distinct().size)
        assertEquals(15, TeamRoster.seats("Video").size)
        assertEquals(12, TeamRoster.seats("Coding").size)
        assertTrue(all.all { it.prompt().contains(it.key) })
    }

    @Test fun individualProfiles() {
        val all = TeamRoster.seats("All")
        assertEquals(31, all.map { it.name }.distinct().size)
        assertEquals(31, all.map { it.voice to it.pitch }.distinct().size)
        assertEquals(27, (TeamRoster.video + TeamRoster.code).map { it.voice }.distinct().size)
        all.forEach {
            assertEquals(it, TeamRoster.addressed(it.name + ", what next?", all))
            assertEquals(it, TeamRoster.addressed(it.person.aliases.substringBefore('|') + " చెప్పు", all))
        }
    }

    @Test fun floorByName() {
        val all = TeamRoster.seats("All")
        assertEquals("All", TeamRoster.command("హే జార్విస్ మీటింగ్ ఆన్ చేయి"))
        assertEquals("Vikram", TeamRoster.addressed("జార్విస్, విక్రమ్ ఈ రోజు రీల్ ఏంటి?",all)?.name)
        assertEquals("Alex", TeamRoster.addressed("Hey Jarvis, ALEX: any suggestions?",all)?.name)
        assertNull(TeamRoster.addressed("Maximize this",all))
        assertNull(TeamRoster.addressed("Vikram",TeamRoster.code))
    }

    @Test fun spokenCommands() {
        listOf("కోడింగ్ టీంతో మీటింగ్ ఆన్ చేయండి","జార్విస్, కోడింగ్ టీమ్‌తో మీటింగ్ ఆన్ చెయ్",
            "కోడింగ్ టీమ్ మీటింగ్ ఆన్ చేయి", "కోడింగ్ టీమ్ తో మీటింగ్ ఓపెన్ చెయ్యండి",
            "Start a meeting with the coding team","open coding meeting room",
            "కోడింగ్ టీంతో మీటింగ్ పెట్టండి").forEach { assertEquals(it,"Coding",TeamRoster.command(it)) }
        listOf("వీడియో టీంతో మీటింగ్ ఆన్ చేయండి","వీడియో టీమ్ మీటింగ్ స్టార్ట్ చేయండి",
            "video team meeting open chey").forEach { assertEquals(it,"Video",TeamRoster.command(it)) }
        listOf("కోడింగ్ టీంతో మీటింగ్ ఆన్ చేయొద్దు","మీటింగ్ రేపు పెట్టండి","do not start coding meeting",
            "కోడింగ్ మీటింగ్ పెట్టాలా","start video meeting later").forEach { assertNull(it,TeamRoster.command(it)) }
    }

    @Test fun nearEndSpeech() {
        val gate = MeetingOnset()
        val frame = byteArrayOf(1,2)
        repeat(20) { assertNull(gate.push(frame,.25f,300f,.03f,.85f,false)) }
        repeat(7) { assertNull(gate.push(frame,.8f,350f,.03f,.75f,false)) }
        assertEquals(12,gate.push(frame,.8f,350f,.03f,.75f,false)?.size)
        repeat(10) { assertNull(gate.push(byteArrayOf(),1f,300f,.02f,.1f,true)) }
    }

    @Test fun sceneCaptions() {
        val parts=ReelEngine.splitWords(listOf(2000L,2000L),"మన కొత్త వీడియో ఇది",4000)
        assertEquals(listOf("మన కొత్త","వీడియో ఇది"),parts)
        assertEquals(listOf("ఒకటి",""),ReelEngine.splitWords(listOf(1000L,2000L),"ఒకటి",900))
    }
    @Test fun roomLaunchFromPartialAudio() {
        val parts = listOf("జార్విస్", "కో", "డింగ్", "టీం", "తో", "మీ", "టింగ్", "రూమ్", "ని", "ఓపెన్", "చేయండి")
        val text=StringBuilder()
        parts.forEach { com.jarvis.assistant.network.LiveStreamGuard.append(text,it) }
        assertEquals("Coding", TeamRoster.command(text.toString()))
        assertEquals("Video", TeamRoster.command("హే జార్విస్ వీడియో టీం మీటింగ్ రూమ్ ని ఓపెన్ చేయండి"))
        assertEquals("All", TeamRoster.command("జార్విస్ మీటింగ్ రూం లోకి ఓపెన్ చేయి"))
        assertEquals("All", TeamRoster.command("Hey Jar vis, open the meet ing room"))
        assertNull(TeamRoster.command("మీటింగ్ రూమ్ ఓపెన్ చేయొద్దు"))
        assertNull(TeamRoster.command("మీటింగ్ రూమ్ ఓపెన్ అయిందా"))
    }
    @Test fun explicitCommandsOnly() {
        assertEquals("All", TeamRoster.command("Hey Jarvis, start team meeting."))
        assertEquals("All", TeamRoster.command("జార్విస్, మీటింగ్ స్టార్ట్ చెయ్"))
        assertEquals("All", TeamRoster.command("అందరినీ మీటింగ్‌కి పిలువు"))
        assertEquals("Video", TeamRoster.command("వీడియో టీమ్ మీటింగ్ పెట్టు"))
        assertEquals("Coding", TeamRoster.command("Start coding meeting"))
        assertEquals("End", TeamRoster.command("మీటింగ్ ముగించు"))
        listOf("when is the meeting", "meeting", "don't start meeting",
            "schedule a meeting", "start meeting tomorrow", "మీటింగ్ పెట్టకు",
            "మీటింగ్ ఎప్పుడు", "call everyone tomorrow").forEach { assertNull(TeamRoster.command(it)) }
    }
}
