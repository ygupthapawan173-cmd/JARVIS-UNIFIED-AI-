# Phase 4 — MYRA independent workspace

Version 8.0.58 (211), additive update based on green 8.0.57.

- Open Settings → MYRA workspace; a full-screen dialog provides an independently authored static decorative orb and profile controls. Back returns to JARVIS settings; it does not switch the voice engine.
- Save model ID, personality, voice, language and continuous-listening preference using the phase 2 dedicated private settings repository. Existing enable flag is preserved; this workspace cannot activate a microphone or network session. Model availability is not verified.
- Load/save on IO dispatcher. Draft state retained on ordinary state recreation. No credentials stored or requested.
- Manifest, original voice engine, persona activity, plugins, signing and updater untouched. Only settings navigation/layout and version metadata change among existing files. No third-party MYRA UI source is redistributed; this is not a pixel-identical MYRA v2.0 interface.
- Pending: actual shared audio ownership adapter, independent credentials, runtime start/stop and wake-word wiring, device UI test. CI compile and existing unit tests are the next verification, not proof of physical-device functionality.

Manual checks after green build: open workspace, save profile, reopen and verify persistence, rotate, cancel, back to JARVIS, check unchanged VEELA settings. Voice must not start from this screen.
