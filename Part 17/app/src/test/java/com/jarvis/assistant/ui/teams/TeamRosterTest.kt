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
