# ULTRON Android

Build from this directory using JDK 17, Android SDK 34 and the checked-in Gradle wrapper.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
./gradlew -PultronArm64=true :app:testReleaseUnitTest :app:lintVitalRelease
```

Debug builds support emulators. The release workflow builds a signed ARM64 APK, checks the existing certificate and publishes update and recovery manifests. Keep the release signing key outside the repository.

The [feature guide](FEATURES.md) describes the active app. For earlier snapshots see the parent repository history. The Android package stays com.jarvis.assistant for compatibility.
