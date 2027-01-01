package com.jarvis.assistant.pro

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Keep the existing Android CI entry point and verify retirement on device. */
@RunWith(AndroidJUnit4::class)
class QuantAndroidRuntimeTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun terminalRemoved() { assertTrue(!ProTools.handles("qox_open_terminal")) }
    @Test fun retiredToolCannotRun() { assertTrue(!QuantProAccess.allowsTool(ctx,"plugin_qox_track_levels")) }
}
