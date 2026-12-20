# JARVIS Unified upgrade verification

Baseline checked 19 December 2026: 8.0.115, commit c9e7cf8f4b21d40e89aa5ef185647c0177f3b2e4. Build workflow 50513028747 (including signature continuity and release publication) and emulator smoke workflow 50513028688 completed successfully; signed APK and update manifest are published in release v8.0.115.

This tracks the eight 9.0 work areas, not a claim of completion of every proposed item. FEATURES.md describes the older 135-feature inventory and should not be treated as a current 60-item completion counter.

| Area | Implemented/observed progress | Remaining verification or scope |
|---|---|---|
| Voice | Audio capture retry policy, playback draining, PCM bounds; 8.0.116 Voice Match startup cleanup, both CI workflows and signed release verified | Physical microphone/noise/echo interruption, long sessions and latency |
| Commands | Existing command parser and previous Telugu fixes; 8.0.117 rejects ambiguous pending confirmations, both CI workflows and signed release verified | Android 16 physical command execution and voice typing checks; retain permissions and lock-screen safeguards |
| AI and context | Configured eligible Gemini routing, bounded rolling memory; 8.0.115 fixes cancellation and explicit favorite deletion; 8.0.118 handles HTTP-date retry hints, CI and signed release verified | Live provider quotas and Telugu voice quality; previous chat history is separate from saved preferences |
| Search | Source-backed research, query deduplication, retrieval time and fallback; 8.0.119 preserves complete source lists for accepted notes, CI and signed release verified | Live news and public market facts with quote/publication time; no order execution |
| Plugins | Store registration health and effective toggle status; 8.0.120 validates UTF-8 imports without silent replacement, CI and signed release verified | Per-plugin compatibility and runtime verification within existing permissions |
| UI | Visible-only audio bridge, power-saver cadence and refresh; 8.0.121 throttles actual orb render work in power saver, CI and signed release verified | Physical animation/power measurements |
| Performance/update | Signed update manifests and recovery policies; 8.0.122 candidate bounds prompt memory rows and columns at the database | Candidate CI and signed release; device RAM, CPU, battery and startup measurements |
| Developer assistance | Reviewed source analysis, suggestions and regression tests | Verify bounded read-only diagnostics and review workflow; no arbitrary execution or automatic deployment of generated code |

## Batch 1 audit (8.0.116 candidate)

Reviewed capture retry and generation cleanup, PCM/playback drain, and turn-boundary regression tests at 8.0.115. Found a Voice Match startup failure path that bypassed the recording cleanup. Candidate transfers recording ownership only after successful startup and releases the failed recording; no changes to voice verification or permission behavior. Local Java 21 source-launcher harness exercised the actual new helper (five startup/state scenarios passed, original ordering reproduced). Android integration and JUnit suite require GitHub CI; physical microphone/recovery and voice interruption remain unverified. Do not advance to Batch 2 until the candidate build and signed release are verified.

## Batch 1 CI follow-up (20 December 2026)

Commit 59634c49a1a3e6aecc695a980d51fae0a4cbf7d2: build 50517371409 and emulator smoke 50517371408 completed successfully. Release v8.0.116 contains the signed APK and update manifest. Physical audio tests are still outstanding.

## Batch 2 audit (8.0.117 candidate)

The pending-confirmation parser previously accepted arbitrary suffixes after affirmative prefixes (for example, a negated continuation or a longer unrelated word). Require an explicit affirmative answer; retain explicit cancellation with a word boundary. The local Java source-launcher harness exercised the actual production classifier: 37/37 cases passed, including 12 inputs falsely accepted by the former affirmative expression. Added Kotlin parser integration regression cases. No accessibility permissions, consent gates, command execution, or lock-screen behavior were expanded. Android CI, signed release, and physical command/voice typing checks remain pending. Do not advance to Batch 3 before the candidate CI and release are verified.

## Batch 2 CI follow-up (20 December 2026)

Commit 366e252768e0f918e75d0e6b4ca53fb2c53f975a: build 50558453025 and emulator smoke 50558452958 succeeded. Release v8.0.117 contains a signed APK and update manifest. Device execution and voice typing remain physically unverified.

## Batch 3 audit (8.0.118 candidate)

The shared Gemini REST/Live cooldown calculation previously interpreted Retry-After only as integer seconds; valid HTTP-date deadlines were ignored. The candidate recognizes date deadlines and oversized numeric delays while preserving the existing minimum and one-day cap, error-code eligibility, and provider RetryInfo handling. Actual production Java helper passed 16/16 local source-launcher cases; added deterministic Kotlin routing regression tests. No provider credentials, model access, or quota limits changed. Telugu chunk splitting is ambiguous without live transcript examples and was not changed speculatively. Android CI, signed release, live provider behavior and real Telugu voice quality remain to be verified. Do not advance to Batch 4 before candidate CI and release verification.

## Batch 3 CI follow-up (20 December 2026)

Commit 4a880789842f87c99677a659e765ffc7a48c25b2: build 50578063518 and emulator smoke 50578063516 succeeded (the initial smoke attempt failed on Maven HTTP 429, then the identical commit passed on retry). Release v8.0.118 contains a signed APK and update manifest. Real provider and Telugu voice testing remain outstanding.

## Batch 4 audit (8.0.119 candidate)

Deep research previously accepted a note with at least one retained source when its other sources were dropped at the 12-source limit. This could present incomplete citations for the note. Register every source returned for a note together or omit the note, retain stable numbering, and disclose omitted responses. This preserves existing budgets without claiming full-page or live-market verification. The actual new Java helper passed 21/21 local source-launcher scenarios; added Kotlin unit integration checks. CI, signing, and real live search testing remain unverified. Do not advance to Batch 5 before the candidate CI and release are verified.

## Batch 4 CI follow-up (20 December 2026)

Commit 019e190f3c6ce4a0ac58444c1bc1b6347968a145: build 50580576058 and emulator smoke 50580575959 completed successfully. Release v8.0.119 contains a signed APK and update manifest. Live search verification remains outstanding.

## Batch 5 audit (8.0.120 candidate)

The bounded plugin import path formerly decoded malformed UTF-8 with replacement characters, which could silently change imported metadata or Telugu text. Reject malformed or unmappable input with a clear import error; keep the existing byte budget and valid text unchanged, including an explicitly encoded replacement character. Actual new Java helper passed 17/17 local source-launcher cases, including 10 formerly silent replacement cases; added Kotlin import integration tests. No plugin permissions, activation behavior, or arbitrary execution capability changed. Candidate CI/signing and per-plugin physical tests remain outstanding. Do not advance to Batch 6 before candidate CI and release verification.

## Batch 5 CI follow-up (20 December 2026)

Commit e9258abd8957457f920052c9b7119ddca270fae2: build 50586262684 and emulator smoke 50586262705 succeeded. Release v8.0.120 contains the signed APK and update manifest. Physical plugin compatibility still needs testing.

## Batch 6 audit (8.0.121 candidate)

The previous power-saver policy throttled native audio bridge messages but not the actual WebGL render loop. Propagate the sampled power mode on page load/resume and when it changes during existing audio updates, and skip extra GPU render/update work at a roughly 30 FPS cadence under power saver. Normal mode and hidden/paused cancellation are unchanged. Executed the actual production JavaScript loop with a deterministic Node frame-clock harness at 60/90/120 Hz; normal mode rendered every frame, saver rendered 30 per simulated second, and mode and visibility transitions passed. The test is stored at Part 17/tests/orb-frame-policy.test.cjs; added Kotlin policy regression checks. This models render scheduling, not measured GPU power or battery savings. Android CI/signing and physical animation/battery measurements remain outstanding. Do not advance to Batch 7 before CI and release verification.

## Batch 6 CI follow-up (20 December 2026)

Commit c88c9df49e38f2b3de3f8afd98969fc584155a06: build 50588639669 and emulator smoke 50588639618 succeeded. Release v8.0.121 contains the signed APK and update manifest. Real GPU and battery measurements remain unverified.

## Batch 7 audit (8.0.122 candidate)

The prompt-memory path loaded every stored memory before retaining only the latest 40. Add a dedicated Room projection selecting category/rawText with the same timestamp ordering and SQL LIMIT 40; preserve all existing storage, full history reads, and user memory operations. Executed both actual DAO SQL statements against synthetic SQLite tables with 0, 1, 39, 40, 41, 1,000 and 10,000 rows; the projected prompt contents matched the original first 40 at each size, and no rows were changed. At 10,000 rows, returned rows fell from 10,000 to 40 (99.6% fewer row objects to materialize), not a measured RAM/CPU speedup. Test: Part 17/tests/memory-prompt-query.test.py. No schema migration or Android permissions changed. Room integration requires CI; actual device performance measurements remain outstanding. Do not advance to Batch 8 before CI and release verification.

## Release acceptance

- Successful build and emulator smoke for the exact candidate commit.
- Signed release and update manifest, with previous signing continuity.
- Install over the prior signed APK on the owner's Android 16 phone.
- Verify a long voice session, interruption, microphone recovery, consented device commands, plugin toggles and live Gemini behavior.
- Record observed timings and failures instead of treating simulated JVM checks as physical device or live provider tests.

## Batch 7 follow-up and Batch 8 candidate (20 December 2026)

8.0.122 b49d2ed81ac797f7b95bf44cfb130d26cec334c3: build 50591245309 and smoke 50591245318 passed; signature continuity and release publication succeeded. Physical metrics remain open. 8.0.123 serializes activity history clear with add so an in-flight write cannot restore cleared entries. A Kotlin interleaving model reproduced stale history before synchronization and empty history after. Android runtime and CI verification pending.
