package com.jarvis.assistant.appfunctionspilot

import androidx.appfunctions.AppFunctionAccessLevel
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import androidx.appfunctions.ExperimentalAppFunctionsApi
import androidx.appfunctions.metadata.AppFunctionMetadata

/** Intentionally isolated: no access to production data or capabilities. */
@OptIn(ExperimentalAppFunctionsApi::class)
@AppFunctionServiceEntryPoint(
    serviceName = "PilotAppFunctionService",
    appFunctionXmlFileName = "pilot_service",
)
abstract class BasePilotAppFunctionService : AppFunctionService() {
    /**
     * Returns a fixed synthetic marker to verify function transport only.
     * No personal information, device state, network request or side effect.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    @AppFunctionAccessLevel(
        level = AppFunctionMetadata.ACCESS_LEVEL_SELF,
        isCompatEnforcementEnabled = true,
    )
    fun ping(): String = "JARVIS_APPFUNCTION_PILOT_OK"
}
