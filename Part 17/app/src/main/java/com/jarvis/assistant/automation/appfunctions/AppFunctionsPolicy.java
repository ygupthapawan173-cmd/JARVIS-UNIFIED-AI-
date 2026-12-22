package com.jarvis.assistant.automation.appfunctions;

/** Read-only native capability classification. Permission alone never enables execution. */
public final class AppFunctionsPolicy {
    public static final int NATIVE_API = 36;
    public enum State {
        NATIVE_API_UNAVAILABLE,
        SERVICE_UNAVAILABLE,
        CROSS_APP_PERMISSION_MISSING,
        CROSS_APP_PERMISSION_PRESENT_UNVERIFIED
    }
    private AppFunctionsPolicy() {}

    public static State evaluate(int sdk, boolean serviceAvailable, boolean crossAppPermission) {
        if (sdk < NATIVE_API) return State.NATIVE_API_UNAVAILABLE;
        if (!serviceAvailable) return State.SERVICE_UNAVAILABLE;
        if (!crossAppPermission) return State.CROSS_APP_PERMISSION_MISSING;
        return State.CROSS_APP_PERMISSION_PRESENT_UNVERIFIED;
    }

}
