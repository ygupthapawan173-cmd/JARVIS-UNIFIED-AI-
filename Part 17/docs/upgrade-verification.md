# JARVIS Unified upgrade verification

Baseline checked 19 December 2026: 8.0.115, commit c9e7cf8f4b21d40e89aa5ef185647c0177f3b2e4. Build workflow 50513028747 (including signature continuity and release publication) and emulator smoke workflow 50513028688 completed successfully; signed APK and update manifest are published in release v8.0.115.

This tracks the eight 9.0 work areas, not a claim of completion of every proposed item. FEATURES.md describes the older 135-feature inventory and should not be treated as a current 60-item completion counter.

| Area | Implemented/observed progress | Remaining verification or scope |
|---|---|---|
| Voice | Audio capture retry policy, playback draining, PCM bounds; 8.0.116 candidate closes Voice Match recordings on startup failure | Candidate Android build/signed release, physical microphone/noise/echo interruption, long sessions and latency |
| Commands | Existing command parser and previous Telugu fixes | Android 16 physical command execution and benign multi-step/voice typing checks; retain permissions and lock-screen safeguards |
| AI and context | Configured eligible Gemini routing, bounded rolling memory; 8.0.115 candidate adds cancellation and explicit favorite deletion fixes | Live provider quotas and Telugu voice quality; previous chat history is separate from saved preferences |
| Search | Source-backed research, query deduplication, retrieval time and fallback | Live news and public market facts with quote/publication time; no order execution |
| Plugins | Store registration health and effective toggle status | Per-plugin compatibility and runtime verification within existing permissions |
| UI | Visible-only audio bridge, power-saver cadence and refresh | Physical animation/power measurements |
| Performance/update | Signed update manifests and recovery policies | Device RAM, CPU, battery, startup measurements; verify each new release's signature |
| Developer assistance | Reviewed source analysis, suggestions and regression tests | Verify bounded read-only diagnostics and review workflow; no arbitrary execution or automatic deployment of generated code |

## Batch 1 audit (8.0.116 candidate)

Reviewed capture retry and generation cleanup, PCM/playback drain, and turn-boundary regression tests at 8.0.115. Found a Voice Match startup failure path that bypassed the recording cleanup. Candidate transfers recording ownership only after successful startup and releases the failed recording; no changes to voice verification or permission behavior. Local Java 21 source-launcher harness exercised the actual new helper (five startup/state scenarios passed, original ordering reproduced). Android integration and JUnit suite require GitHub CI; physical microphone/recovery and voice interruption remain unverified. Do not advance to Batch 2 until the candidate build and signed release are verified.

## Release acceptance

- Successful build and emulator smoke for the exact candidate commit.
- Signed release and update manifest, with previous signing continuity.
- Install over the prior signed APK on the owner's Android 16 phone.
- Verify a long voice session, interruption, microphone recovery, consented device commands, plugin toggles and live Gemini behavior.
- Record observed timings and failures instead of treating simulated JVM checks as physical device or live provider tests.
