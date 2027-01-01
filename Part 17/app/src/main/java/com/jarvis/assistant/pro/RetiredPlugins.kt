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
    // Remove retired listings without erasing user-edited local packages.
    private val retiredListings = setOf("bug_hunter","jarvis_development_studio","jarvis_feature_discovery",
        "jarvis_source_reader","pro_coder","universal_tool_studio_rw")
    fun isStoreRetired(id: String, category: String): Boolean =
        isRetired(id) || id.trim().lowercase(Locale.ROOT) in retiredListings || category.equals("games", ignoreCase = true)
}
