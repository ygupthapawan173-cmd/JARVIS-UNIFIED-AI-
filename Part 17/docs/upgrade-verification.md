# JARVIS Unified upgrade verification

Baseline checked 19 December 2026: 8.0.114, commit 38c887e8f7e40e7c52893b3f1121f4f0783cb401. Both Android build and emulator smoke workflows completed successfully; signed APK and update manifest are published in release v8.0.114.

This tracks the eight 9.0 work areas, not a claim of completion of every proposed item. FEATURES.md describes the older 135-feature inventory and should not be treated as a current 60-item completion counter.

| Area | Implemented/observed progress | Remaining verification or scope |
|---|---|---|
| Voice | Audio capture retry policy, playback draining, PCM bounds | Physical microphone/noise/echo interruption, long sessions and latency |
| Commands | Existing command parser and previous Telugu fixes | Android 16 physical command execution and benign multi-step/voice typing checks; retain permissions and lock-screen safeguards |
| AI and context | Configured eligible Gemini routing, bounded rolling memory; 8.0.115 candidate adds cancellation and explicit favorite deletion fixes | Live provider quotas and Telugu voice quality; previous chat history is separate from saved preferences |
| Search | Source-backed research, query deduplication, retrieval time and fallback | Live news and public market facts with quote/publication time; no order execution |
| Plugins | Store registration health and effective toggle status | Per-plugin compatibility and runtime verification within existing permissions |
| UI | Visible-only audio bridge, power-saver cadence and refresh | Physical animation/power measurements |
| Performance/update | Signed update manifests and recovery policies | Device RAM, CPU, battery, startup measurements; verify each new release's signature |
| Developer assistance | Reviewed source analysis, suggestions and regression tests | Verify bounded read-only diagnostics and review workflow; no arbitrary execution or automatic deployment of generated code |

## Release acceptance

- Successful build and emulator smoke for the exact candidate commit.
- Signed release and update manifest, with previous signing continuity.
- Install over the prior signed APK on the owner's Android 16 phone.
- Verify a long voice session, interruption, microphone recovery, consented device commands, plugin toggles and live Gemini behavior.
- Record observed timings and failures instead of treating simulated JVM checks as physical device or live provider tests.
