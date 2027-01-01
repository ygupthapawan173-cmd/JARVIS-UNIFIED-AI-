package com.jarvis.assistant.pro

import java.util.Locale

/** Retire first-party companion/game packages, without touching unrelated imported skills. */
object RetiredPlugins {
    const val MESSAGE = "This plugin has been permanently retired from the active ULTRON catalog."
    private val gameIds = setOf("air_hockey", "carrom_pro", "game_2048", "memory_match", "pool_clear", "screen_game_buddy", "snake_game", "tic_tac_toe")
    fun isRetired(id: String): Boolean {
        val key = id.trim().lowercase(Locale.ROOT)
        return key == "jarvis_quant_omega_x" || key.startsWith("veela_") || key == "veela" || key in gameIds
    }
    fun isStoreRetired(id: String, category: String): Boolean =
        isRetired(id) || category.equals("games", ignoreCase = true)
}
