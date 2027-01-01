package com.jarvis.assistant.pro

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetiredPluginsTest {
    @Test fun retiredPackagesAndStoreGames() {
        for (id in listOf("jarvis_quant_omega_x", "veela", "VEELA_unbound", "veela_emotional_core", "air_hockey", "carrom_pro", "game_2048", "memory_match", "pool_clear", "screen_game_buddy", "snake_game", "tic_tac_toe")) {
            assertTrue(RetiredPlugins.isRetired(id))
        }
        for (id in listOf("study_buddy", "my_app")) {
            assertFalse(RetiredPlugins.isRetired(id))
            assertFalse(RetiredPlugins.isStoreRetired(id, "skills"))
        }
        assertFalse(RetiredPlugins.isRetired("pro_coder"))
        assertTrue(RetiredPlugins.isStoreRetired("pro_coder","coding"))
        assertTrue(RetiredPlugins.isStoreRetired("other_game", "games"))
        assertFalse(RetiredPlugins.isRetired("other_game"))
    }
}
