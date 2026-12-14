# MYRA integration — stage 1

Additive coordinator from the host-tested phase 1 patch, based on main 1db5d264326559799f436ae106a312307419c0d1. The v8.0.48 signed APK remains unchanged. v8.0.55 (208) is a higher-version update candidate based on the existing maintained main, not a byte-identical v8.0.48 rollback.

The independently authored pure Kotlin state machine requires actual stop acknowledgement before starting another engine, rejects stale callbacks and concurrent requests, and blocks on stop timeout. Wake routing requires an externally verified transcript. The 22 host JVM checks are also wired into the Android unit-test source set as one JUnit regression test.

No original app runtime files, permissions, voice engine, plugin content, signing or updater files have been changed; the only existing file changed is the Android version metadata. The current loader is retained. No uploaded MYRA source is redistributed. No active MYRA service, acoustic wake word, UI, or settings are shipped in this phase. Actual engine and microphone lifecycle adapters, source reuse rights, Android compatibility and physical-device testing remain pending.

To run the isolated original host tests from the repository root with JDK and Kotlin JVM compiler:
    bash integration/myra/run-mode-tests.sh
