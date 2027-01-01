package com.jarvis.assistant.pro

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Keep the existing Android CI entry point and verify retirement on device. */
@RunWith(AndroidJUnit4::class)
class QuantKeylessImportIntegrationTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun storeRetired() { assertTrue(RetiredPlugins.isStoreRetired("jarvis_quant_omega_x","tools")) }
    @Test fun importBlocked() { assertTrue(JvaPlugins.install(ctx, """{"jva":1,"id":"jarvis_quant_omega_x","name":"Retired"}""") == RetiredPlugins.MESSAGE) }
}
