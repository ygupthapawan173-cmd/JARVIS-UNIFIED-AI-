package com.jarvis.assistant.automation.appfunctions

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Uses public Android APIs only. Does not obtain roles, request privileges or invoke functions. */
object AppFunctionsStatus {
    // Context.APP_FUNCTION_SERVICE was added in SDK 36. The documented string overload
    // lets the native availability probe coexist with our current compileSdk 34.
    private const val SERVICE = "app_function"
    private const val CALLER_PERMISSION = "android.permission.EXECUTE_APP_FUNCTIONS"

    fun report(context: Context): String {
        val sdk = Build.VERSION.SDK_INT
        if (sdk < AppFunctionsPolicy.NATIVE_API) {
            return "AppFunctions: native Android 16+ API not available (extensions not checked). Existing command router active."
        }

        val serviceAvailable = runCatching { context.getSystemService(SERVICE) != null }.getOrNull()
        val callerPermission = runCatching {
            context.checkSelfPermission(CALLER_PERMISSION) == PackageManager.PERMISSION_GRANTED
        }.getOrNull()
        if (serviceAvailable == null || callerPermission == null) {
            return "AppFunctions: capability check unavailable. No OS function called; existing command router active."
        }
        val state = AppFunctionsPolicy.evaluate(sdk, serviceAvailable, callerPermission)
        val availability = when (state) {
            AppFunctionsPolicy.State.NATIVE_API_UNAVAILABLE -> "Native API unavailable"
            AppFunctionsPolicy.State.SERVICE_UNAVAILABLE -> "OS service not exposed"
            AppFunctionsPolicy.State.CROSS_APP_PERMISSION_MISSING -> "OS service detected; cross-app caller permission not granted"
            AppFunctionsPolicy.State.CROSS_APP_PERMISSION_PRESENT_UNVERIFIED -> "OS service and caller permission detected; function eligibility unverified"
        }
        return "AppFunctions: $availability. Production execution is disabled; existing command router active."
    }
}
