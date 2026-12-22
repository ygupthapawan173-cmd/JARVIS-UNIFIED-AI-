# Isolated Android AppFunctions 1.0.0 pilot

This intentionally separate test application is **not** included in the production JARVIS APK, uses a different application ID, has no launcher activity and does not request caller permissions, Internet, accessibility or access to JARVIS data. It gives an SDK/Gradle migration path a small, independently testable target. The only registered function returns a fixed string and uses same-UID-only access with Jetpack compatibility enforcement. No external cross-app action is enabled.

## Prerequisites and manual validation

- JDK 17, Android SDK platform 37, Gradle 9.3.1, Android Gradle Plugin 9.1.0, KSP 2.3.15.
- Debug-only separate app with AndroidX AppFunctions and compiler 1.0.0.
- API 36+ supported device. Do not install over production JARVIS or change role, permissions or system policy.

From this directory using a separately installed compatible Gradle:

    gradle assembleDebug assembleDebugAndroidTest --no-daemon

Then, with a connected authorized test device:

    gradle connectedDebugAndroidTest --no-daemon

If the OS has not indexed the newly installed package, check the OS registration using:

    adb shell cmd app_function list-app-functions --package com.jarvis.assistant.appfunctionspilot

Rerun the same-package instrumentation test after normal OS indexing. Success requires the exact marker JARVIS_APPFUNCTION_PILOT_OK. The shell must not be used to bypass same-UID access restrictions. A missing service, unsupported device, build/KSP error or denied call is a failed pilot, not a success.

Production remains on compileSdk 34/AGP 8.7.2. Upgrade Android toolchain separately with regression tests, then verify caller eligibility, explicit function allowlist, cancellation and fallback before enabling any real app function. No cross-app permissions should be added automatically.

Official references:
- https://developer.android.com/ai/appfunctions/add-appfunctions
- https://developer.android.com/jetpack/androidx/releases/appfunctions
- https://developer.android.com/reference/android/app/appfunctions/AppFunctionManager
- https://developer.android.com/reference/kotlin/androidx/appfunctions/AppFunctionAccessLevel

Status: source/configuration prepared; separate Gradle project not yet built or installed. Main APK does not execute AppFunctions.
