# MYRA phase 2 — isolated configuration and session boundary

Independent Kotlin implementation, based on the phase 1 maintained main. The supplied MYRA v2.0 source was inspected: SettingsActivity uses myra_prefs/personality_mode while ForegroundVoiceService uses Constants-based keys; GeminiLiveClient contains a hard-coded model. This motivates one independent typed profile rather than copying those incompatible settings. No uploaded third-party code or assets are included.

- Default MYRA is disabled. No model is assumed available. A syntactically valid model ID must be configured before enabling; availability is a future provider check.
- Separate private preference namespace for non-secret settings only. No key storage or migration of the existing assistant preferences.
- Session generation fence rejects obsolete callbacks. A real Android engine adapter must serialize callback application, close sockets and release audio resources before acknowledging stops to the phase 1 coordinator. The fence alone does not stop a recorder or network session.
- Fourteen host JVM checks pass; Android JUnit wrapper invokes the same checks.
- No user-facing MYRA screen, real voice session, wake recognition or service registration in this phase. No modifications to original voice pipeline, permissions, plugin loader, VEELA files, signing or updater. The Android adapter is not yet device-tested.
- Version 8.0.56 (209) is an additive upgrade to maintained main, not an exact v8.0.48 behavior restore. Source redistribution rights and real-device integration remain pending.

Run from root: bash integration/myra/run-profile-tests.sh
