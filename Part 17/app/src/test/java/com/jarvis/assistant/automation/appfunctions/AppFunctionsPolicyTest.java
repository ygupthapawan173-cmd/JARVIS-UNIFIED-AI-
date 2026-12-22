package com.jarvis.assistant.automation.appfunctions;
import org.junit.Test;
import static org.junit.Assert.*;

public class AppFunctionsPolicyTest {
    @Test public void capabilityAndPermissionAreIndependent() {
        assertEquals(AppFunctionsPolicy.State.NATIVE_API_UNAVAILABLE, AppFunctionsPolicy.evaluate(35, true, true));
        assertEquals(AppFunctionsPolicy.State.SERVICE_UNAVAILABLE, AppFunctionsPolicy.evaluate(36, false, true));
        assertEquals(AppFunctionsPolicy.State.CROSS_APP_PERMISSION_MISSING, AppFunctionsPolicy.evaluate(36, true, false));
        assertEquals(AppFunctionsPolicy.State.CROSS_APP_PERMISSION_PRESENT_UNVERIFIED, AppFunctionsPolicy.evaluate(36, true, true));
    }

    @Test public void permissionCannotOverrideNativeOrServiceAvailability() {
        for (int sdk : new int[]{26, 34, 35}) {
            for (boolean service : new boolean[]{false, true}) {
                for (boolean permission : new boolean[]{false, true}) {
                    assertEquals(AppFunctionsPolicy.State.NATIVE_API_UNAVAILABLE,
                        AppFunctionsPolicy.evaluate(sdk, service, permission));
                }
            }
        }
        for (int sdk : new int[]{36, 37, 99}) {
            assertEquals(AppFunctionsPolicy.State.SERVICE_UNAVAILABLE, AppFunctionsPolicy.evaluate(sdk, false, false));
            assertEquals(AppFunctionsPolicy.State.SERVICE_UNAVAILABLE, AppFunctionsPolicy.evaluate(sdk, false, true));
            assertEquals(AppFunctionsPolicy.State.CROSS_APP_PERMISSION_MISSING, AppFunctionsPolicy.evaluate(sdk, true, false));
            assertEquals(AppFunctionsPolicy.State.CROSS_APP_PERMISSION_PRESENT_UNVERIFIED, AppFunctionsPolicy.evaluate(sdk, true, true));
        }
    }
}
