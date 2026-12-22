package com.jarvis.assistant.appfunctionspilot

import androidx.appfunctions.AppFunctionData
import androidx.appfunctions.AppFunctionManager
import androidx.appfunctions.ExecuteAppFunctionRequest
import androidx.appfunctions.ExecuteAppFunctionResponse
import androidx.appfunctions.ExperimentalAppFunctionsApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Genuine OS/library self-call; no shell identity or privileged permissions. */
@OptIn(ExperimentalAppFunctionsApi::class)
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36)
class PilotDeviceTest {
    @Test
    fun samePackagePingThroughAppFunctions() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = requireNotNull(AppFunctionManager.getInstance(context)) {
            "AppFunctions unavailable on this device"
        }
        val result = withTimeout(15_000L) {
            manager.executeAppFunction(
                ExecuteAppFunctionRequest(
                    targetPackageName = context.packageName,
                    functionIdentifier = "com.jarvis.assistant.appfunctionspilot.BasePilotAppFunctionService#ping",
                    functionParameters = AppFunctionData.EMPTY,
                )
            )
        }
        assertTrue("Expected a successful same-package call", result is ExecuteAppFunctionResponse.Success)
        val data = (result as ExecuteAppFunctionResponse.Success).returnValue
        assertEquals("JARVIS_APPFUNCTION_PILOT_OK",
            data.getString(ExecuteAppFunctionResponse.Success.PROPERTY_RETURN_VALUE))
    }
}
