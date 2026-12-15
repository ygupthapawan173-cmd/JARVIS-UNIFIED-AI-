package com.jarvis.assistant.pro
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class QuantKeylessMigrationTest {
    @Test fun deletesOnlyLegacyQuantDataPreferences() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        for(name in QuantKeylessMigration.legacyPreferences) context.getSharedPreferences(name,0).edit().putString("fixture","old").commit()
        val unrelated=context.getSharedPreferences("quant_keyless_migration_test_unrelated",0)
        unrelated.edit().putString("fixture","keep").commit()
        assertTrue(QuantKeylessMigration.clear(context))
        for(name in QuantKeylessMigration.legacyPreferences) assertTrue(context.getSharedPreferences(name,0).all.isEmpty())
        assertEquals("keep",unrelated.getString("fixture",null))
        unrelated.edit().clear().commit()
    }
}
