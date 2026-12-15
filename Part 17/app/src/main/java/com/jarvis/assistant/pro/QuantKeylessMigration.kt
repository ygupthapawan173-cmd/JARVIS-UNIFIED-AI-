package com.jarvis.assistant.pro
import android.content.Context
/** Removes only old Quant data credentials. Never touches shared voice or signing configuration. */
internal object QuantKeylessMigration {
    val legacyPreferences=listOf("quant_service_config","quant_stock_data_config","quant_nft_data_config")
    @Synchronized fun clear(context:Context):Boolean {
        val app=context.applicationContext
        return legacyPreferences.map { name ->
            runCatching { app.getSharedPreferences(name,Context.MODE_PRIVATE).edit().clear().commit() &&
                app.deleteSharedPreferences(name) }.getOrDefault(false)
        }.all { it }
    }
}
