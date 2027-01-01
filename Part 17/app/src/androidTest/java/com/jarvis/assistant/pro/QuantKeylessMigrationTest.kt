package com.jarvis.assistant.pro

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Keep the existing Android CI entry point and verify retirement on device. */
@RunWith(AndroidJUnit4::class)
class QuantKeylessMigrationTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun existingInstallBlocked() { assertTrue(!JvaPlugins.isEnabled(ctx,"jarvis_quant_omega_x")) }
    @Test fun cannotReactivate() { assertTrue(JvaPlugins.setEnabled(ctx,"jarvis_quant_omega_x",true) != null) }
}
