# JARVIS Core Upgrade Backlog

Research checkpoint: 22 December 2026 (IST)
Target: ygupthapawan173-cmd/JARVIS-UNIFIED-AI-, main / Part 17 (verify active source path before changes).
Status: incremental production implementation; see audit below. Hardware, cloud quota, and provider-pilot results remain pending.

## A. Five approved items — pending source audit and integration

- [ ] A1. Android AppFunctions 1.0.0: inspect caller permissions, supported functions and provider preview. Pilot with an authorized, harmless function; retain existing command fallback. https://developer.android.com/jetpack/androidx/releases/appfunctions
- [ ] A2. Gemini session resumption: latest handle, GoAway, reconnect, context compression where supported. Preserve atomic session/queue guard and prevent stale audio. https://ai.google.dev/gemini-api/docs/live-session
- [ ] A3. Jetpack Tracing 2.0.5 stable: measure voice first-frame, interruption, reconnect, device action and startup latency; no sensitive transcript logging. https://developer.android.com/jetpack/androidx/releases/tracing
- [ ] A4. AppSearch 1.1.0 stable: private, bounded indexing of existing authorized memory/preferences, opt-out and deletion propagation; no heavy local model. https://developer.android.com/jetpack/androidx/releases/appsearch
- [ ] A5. Gotcha device tool architecture: review source and license; independently implement only missing permitted command improvements in existing router. Keep Gemini-only provider and existing permission boundaries. https://github.com/samosa-ai-com/Gotcha

## B. Advanced candidates — research/pilot before production

- [ ] B1. Gemini Live 1 (2026-12-16): compare Telugu voice accuracy, interruption, latency, tools and free-tier quota in isolated test. Preserve locked production model unless explicitly authorized to change. https://blog.google/innovation-and-ai/models-and-research/gemini-models/gemini-live-duplex-1/
- [ ] B2. Gemini Live Duplex 1 (2026-12-16): pilot full-duplex, prevent echo and repeated turns; primarily English optimized; not intended for always-on apps. Free tier exists but account-specific quota must be verified. https://aistudio.google.com/docs/pricing#gemini-live-duplex-1
- [ ] B3. Gemini Transcribe Live 1 (2026-12-10): optional online STT test with up to 1000 custom vocabulary terms, Telugu-English mixed commands/brand names; compare against incumbent STT, no permanent extra streaming without quota/privacy verification. https://blog.google/innovation-and-ai/models-and-research/gemini-models/gemini-transcribe-1/
- [ ] B4. Live Interactions API + WebRTC: evaluate network switching and jitter against existing WebSocket; do not replace stable transport unless measured benefit. https://aistudio.google.com/docs/live-api/live-interactions
- [ ] B5. Oboe/AAudio: benchmark AudioRecord/AudioTrack latency and glitches against optional native audio transport. Integrate only if no echo/lock-screen/battery regression. https://github.com/google/oboe
- [ ] B6. Cronet / HTTP3: pilot for ordinary HTTPS search/text requests ONLY if supported; preserve WebSocket and current fallback path; never claim it eliminates provider 429. https://developer.android.com/develop/connectivity/cronet
- [ ] B7. AndroidX Core 1.20.0 (2026-12-16): verify Kotlin, AGP, SDK compatibility and scope relevant listener lifecycle cleanup; do not upgrade dependencies blindly. https://developer.android.com/jetpack/androidx/releases/core

## Execution order
1. Audit actual current main and baseline tests; identify already-implemented items and duplicated functionality.
2. Implement A3 diagnostics first; baseline voice, commands, CPU/RAM/battery/startup.
3. A2, A5 narrow reliability fixes, then A4 bounded memory search and A1 isolated pilot.
4. Evaluate B items individually, only after compatibility and quota checks. Existing production model lock remains unless user authorizes changes. No paid services or additional secrets; free-tier cloud use subject to quota.
5. Verify unit/regression tests, APK build, signer/update compatibility and Android 16 physical-device behavior before declaring completion. Main-only push and versionCode bump if release is authorized.

## Acceptance and non-goals
- Orb/home/settings layout stays unchanged; no new dashboard, coding agent, video studio or meeting room.
- Maintain Telugu/English commands, Gemini-only voice core, permitted lock-screen behavior, current security/permission boundaries, and signed in-app updates.
- No claims of 100% reliability or successful device tests without evidence. No new offline STT/TTS/wake-word subsystem; AppSearch is local storage/indexing, not an offline chat model.
- Track free-tier quotas and fail gracefully; no usage-limit bypass. A1 platform integration remains conditional on OS caller permission, supported app functions and availability of preview where applicable.

## Source audit and 9.0.22 staged changes
Audit baseline: 1ff374b10cfc5e5607faa536ee32034d679358bb (9.0.21, build 319). Baseline GitHub build 207 succeeded. Active project uses compileSdk/targetSdk 34, AndroidX core-ktx 1.13.1, OkHttp 4.12.0, Room 2.6.1. Recovery APK reserves version code 320, therefore next application build code is 321.

- A1: no AppFunctions dependency currently. Production SDK/toolchain and caller permission compatibility require a pilot; not enabled.
- A2: existing reconnect/backoff is retained. Added handling for provider GoAway deadline and explicit inactivity close; stale renewal jobs must match the original connection epoch. Full resumption handles/context restoration are not enabled because the existing LIVE callback resets autonomous task state; replayed tool calls and account/model eligibility require a separate test.
- A3: added actual platform Trace and bounded process-local timing metrics for setup, incoming message handling and command execution. Existing wake diagnostic report shows aggregate timings. No new Jetpack dependency until compatibility is verified.
- A4: existing Room private search retained; SQL wildcard characters are now treated literally. Actual AppSearch indexing/deletion synchronization remains a pilot, not claimed as integrated.
- A5: existing explicit command routing and accessibility permission boundaries preserved. Instrumented existing command executor. No third-party source copied.
- B1/B2/B3/B4: no production Gemini model/transport replacement. Account-specific free tier, Telugu recognition, replay/echo, WebRTC permission/runtime and model locks need validation.
- B5/B6: Oboe/AAudio and HTTP/3 remain comparative device/network tests; current AudioRecord/AudioTrack and OkHttp stay in use.
- B7: do not upgrade AndroidX Core blindly against compileSdk 34. Resolve compatible build tooling first.

No new Coding, Video, Meeting, or dashboard features. No paid calls, API keys, new permissions, signing or CI policy changes. Device hardware test and final CI result are required before any claims of full integration.

Local verification: Java helpers compiled with Java 17 source/target on the installed JDK; standalone concurrency smoke verified 8,000 aggregate records and maintenance policy cases. Six actual SQLite literal-search cases passed (including %, _, Telugu, case-insensitive ASCII and blank input). Full Android Kotlin/Gradle build awaits GitHub Actions; no physical-device or real provider test claimed.

## 9.0.23 — Session-bound tool requests (A2 / A5)

9.0.22 build #208 and Quant Android native smoke #73 passed. New production transport changes issue bounded, unique local tickets for incoming tool calls. Each ticket binds the provider ID and tool name to a specific socket epoch; disconnect, close, failure and new connections invalidate old tickets. Tool execution checks the ticket before queuing and again when it acquires the existing execution mutex. Tool responses are consumed once and use the original provider ID only on the originating connection. Closing an old epoch cannot invalidate a newer epoch. A previously started device action cannot be undone by this transport guard; no automatic replay is introduced. Raw tool result logging is removed from the socket. Full provider session-resumption handles remain disabled pending model-specific live testing and verified replay policy. No new models, dependencies, UI, or permissions.

Local Java 17 source/target compile and standalone smoke passed: cross-socket reuse, stale epoch, mismatched tool name, one-shot claim, bounded pending capacity, empty provider ID, and 6,400 concurrent claims across 50 rounds (exactly one winner per round). Kotlin/Android compile and device verification await CI and physical testing.

## 9.0.24 — Private Smart Memory search (A4 native AppSearch pilot)

9.0.23 APK build #209 and runtime smoke #74 passed. The existing Saved Memories UI now retains literal search (including values) and adds a debounced, word-order-independent second pass for alphabetic/numeric multiword queries with no literal match. Unicode normalization retains Telugu combining marks. Room stays authoritative, category selection and chronological order remain unchanged, and the previous query job is cancelled on new input, edits, or deletion snapshots. Destructive keyword searches and voice recall are unchanged.

For eligible searches on API 31+, the Android platform AppSearch API gets a bounded snapshot (at most 128 documents; 128 words per document), using per-query keyed digests and transient ordinal IDs rather than raw saved text or database IDs. Its schema is hidden from system UI and grants no external sharing. Unique namespace, 60-second TTL, best-effort removal, and an ephemeral key protect against stale results. The AppSearch result is accepted only if it agrees with deterministic local results; old Android versions, timeout, busy index, partial results and failures use local matching. Native calls run off the main thread, are deadline bounded, and do not modify Room. This is an actual native-platform pilot, not the separate Jetpack AppSearch 1.1.0 dependency or a proven latency improvement. No new keys, permission, models, cloud calls, screens, or database migrations.

Local Java 17 source/target compilation and smoke passed 4,000 randomized mixed-script matches/nonmatches plus Unicode normalization, wildcard/punctuation isolation, empty and bounded query/document tests. Added a separate API 31+ synthetic Android instrumentation test for the actual AppSearch backend; it has not yet been run on hardware. Full Android compile and APK signing await CI.

## 9.0.25 — Native AppFunctions readiness and isolated provider pilot (A1)

9.0.24 build #210 and runtime smoke #75 passed. Current official AppFunctions setup guide requires compileSdk 37 and AGP 9.1.0 or higher; production still uses 34/8.7.2. Cross-package execution requires caller authorization. Upgrading the entire Android build system or elevating privileges without separate validation would risk the current baseline.

Added a read-only native service/permission probe in existing wake diagnostics and /appfunctions command; it uses the public string service lookup and permission check, never invokes an OS function or changes roles. It distinguishes missing native API, service, caller permission and unverified available caller permission. Existing command routing remains unchanged. Added separate `pilots/appfunctions` project pinned to AppFunctions 1.0.0, with a same-UID-only synthetic ping provider and same-package instrumentation test. It has no JARVIS data, actual device actions, network permissions, or production app linkage. This standalone project is not part of main APK builds; compilation, OS indexing and hardware tests remain pending. No production AppFunctions execution is claimed.

Local Java 17 source/target compile and 400 native SDK/service/caller-permission classification combinations passed; all three pilot XML files parsed and static isolation checks passed. Standalone AndroidX pilot cannot be built in the current environment (no Android SDK/Gradle). Production Android CI and physical-device checks remain pending.

## 9.0.26 — Strict typed device command routing and atomic action epochs

9.0.25 APK build #211 and Android runtime smoke #76 passed. Volume, brightness and torch model tool fallback now decode explicit typed arguments and dispatch through the same existing CommandExecutor as deterministic voice commands. Missing booleans, coercible strings, fractional/nonfinite or out-of-range percentages, and relative requests with conflicting percentages are rejected without mutation. The provider schema describes the required exact percentage for set and omission for relative actions. Exact local transcript priority, owner verification, tool response tickets, current permissions and existing command result reporting are preserved. No third-party Gotcha source/dependency was imported; this is an independently implemented typed router, not an integration of its model or runtime.

SerializedActionExecutor previously changed cancellation and generation in separate atomics. Its new synchronized gate transitions both together and checks the same state snapshot before waiting and after obtaining the execution mutex. This prevents an older queued epoch from becoming eligible when a fresh task opens. A mutation that has already started is not rolled back or forcibly cancelled by this gate.

Local Java 17 source/target compilation and independent harness: 246 decoder cases, 6,400 concurrent stale-epoch checks and 400 epoch state checks passed. JUnit regression tests added for CI. Full Kotlin/Android build, signed APK, live provider response compatibility and physical command behavior remain pending CI/device verification. No new keys, paid services, dependencies, permissions, UI, or CI/signing changes.

## 9.0.27 — Gemini Live smart connection recovery (A2)

9.0.26 APK build #212 and runtime smoke #77 passed. The production WebSocket now tracks one legal connection phase and monotonic attempt identifier. Lifecycle callbacks and incoming message processing share the transport synchronization boundary; a stale or terminal socket cannot update the fresh attempt, accept new tool tickets, or emit incoming audio/text callbacks. Outbound operations no longer race the socket replacement; closing immediately stops readiness and retires tool tickets. A 15-second bounded connect/setup watchdog retires an attempt only while it is pending, and a refused setup send uses the existing transient backoff. An acknowledgement (or the existing first-content fallback) cancels that attempt's watchdog. Late model discovery is checked against the original terminal epoch before changing the model or reporting a fatal error.

Structured 429/502/503/504 server errors now retire the old attempt and reuse the existing provider retry policy even if no close callback follows. Quota and provider cooldowns are explicitly non-expeditable; replacing a transient wait clears its old wake ticket. Authentication errors retire the old attempt without automatic replay. Existing Gemini model allowlist, API key configuration, voice UI, owner verification, raw PCM buffering policy, permissions, and tool-response leases are unchanged. No new credentials, dependencies, paid services, or provider session resumption handles are enabled. Existing queued mic frames are not claimed to be fully epoch-bound; actual audio timing, lock-screen continuity, session resumption/context compression, and provider compatibility still require separate validation.

Local Java 17 source/target compile of production phase gate and production tool lease plus standalone harness: 1,324 state/lease assertions and 25,600 concurrent stale-callback checks passed. Added JUnit phase/late callback and pending-retry regressions for CI. Full Kotlin/Android build, provider handshake timing, signed APK, and device tests remain pending.

## 9.0.28 — Fresh, attempt-scoped microphone PCM and retired playback cleanup (A2)

9.0.27 APK build #213 and runtime smoke #78 passed. Replaced the service's unqualified 150-chunk startup/transport queue with a monotonic-clock, bounded PCM buffer (75 frames, 48,000 bytes, maximum 1,500 ms age). Variable-sized reads obey the byte cap as well as the frame cap. The first startup handoff is scoped to the current active conversation and only the first socket attempt. Subsequent pending PCM is owned by a unique transport route, drained once in capture order by the mic thread, and rejected when an attempt closes, fails, renews, or the input is muted. Unmute issues a new route; old route callbacks cannot offer or drain its queue. Failed sends discard the detached remaining batch rather than replaying it. Playback-time echo suppression and owner verification still use their existing paths; start/stop generation guards prevent callbacks from an older service conversation targeting the new one.

The ready transport retirement callback clears the old autonomous PCM and flushes the existing AudioPlayer software queue and AudioTrack buffer before the next connection can produce output. It does not automatically resend requests or finalize an interrupted transcript. Pending speech older than the age limit, or from a connection before a new attempt, is intentionally dropped; a user may need to repeat an interrupted request. Already played sound and data previously accepted by the network cannot be recalled. No added model, key, dependency, permission, UI, or provider session-resumption feature.

Local Java 17 source/target compilation of the actual buffer and standalone harness passed 788 freshness, FIFO, bounds, copy, one-shot and state assertions, plus 12,800 concurrent stale-route offer/drain checks. Added JUnit tests. This verifies the pure queue, not the actual microphone, WebSocket, DAC, or network timing. Full Kotlin/Android build, APK signing, live Gemini compatibility and physical device echo, wake/lock-screen and mute tests remain pending.

## 9.0.29 — Turn-scoped voice verification, tool dispatch and transcript completion

9.0.28 APK build #214 and runtime smoke #79 passed. Added a monotonic local VoiceTurnGate. A biometric result must match the current unsealed turn before it can change verification or establish a lease; explicit denial or provider completion seals verification. The existing 120-second owner lease is now measured against a positive wake/voice match on the elapsed-realtime clock, not granted on session startup or refreshed merely by inherited authorization. Existing matching tolerance is retained only for an extracted vector. Explicit in-app text remains a separate trusted turn without granting a biometric lease. Owner checks are only enforced when the existing owner-voice setting and profile require them. Unverified no-input tools no longer bypass owner verification. Stop/cancel remains available as an immediate brake; shutdown/standby require current owner authorization in owner-only mode.

Pending tool calls carry the originating local turn, socket and transcript snapshot. Verification drains only that turn; dispatch checks both the turn and existing transport ticket before and after acquiring the execution mutex. Local fallback commands also check the turn before dispatch. Already-started device mutations cannot be rolled back. Transcript snapshots and clears are synchronized, retired/replacement transports discard incomplete local turn state, and playback completion is requested/claimed once for the originating turn. Unverified speech is not used to learn preferences; existing user-visible ignored-turn history is retained. A late response without a provider turn ID on the same connection cannot be perfectly identified by local bookkeeping alone. Real speaker recognition accuracy, actual lease behavior, typed input, lock-screen commands and concurrent audio/UI behavior need device verification.

Local Java 17 source/target compile and standalone harness of the production gate passed 525 lease/lifecycle/finalization assertions and 25,600 concurrent stale-turn match/denial/finalization/authorization checks. JUnit regression tests added. No model, dependency, key, new permission, UI, or CI/signing change. Full Kotlin Android build and hardware tests pending.

## 9.0.30 — Turn-scoped duplicate prevention and device result evidence

9.0.29 APK build #215 and runtime smoke #80 passed. Simple device controls (explicit flashlight, media volume, brightness, scroll, back and app launch) now share the current VoiceTurnGate action reservation between direct transcript tools, typed model fallback for flashlight/volume/brightness, and local transcript fallback. Canonical keys follow executor semantics: relative direction, clamped percentage, torch state, normalized app/direction. Different keys may execute; a previously claimed key cannot be replayed in the same local turn even after an intermediate action, finalization, a failure or an uncertain result. A genuine new input turn clears the bounded 64-key reservation set; stale or unverified owner turns cannot reserve an action. Intentional autonomous multi-step actions are not globally deduplicated. Aliases that resolve to the same app are not globally canonicalized; no cross-session exactly-once guarantee. A mutation already dispatched cannot be undone.

Volume retains actual Android stream readback; brightness now checks manual mode and the stored legacy brightness value (not physical panel brightness). Torch API acceptance and navigation dispatch are explicitly reported as unverified, as is an app-launch request without foreground evidence. No optimistic hardware-verification flag. Existing owner, permissions, lock-screen, command routes, UI, signed APK workflow, and two Gemini slots unchanged.

Production Java 17 gate compile and standalone harness: 178 sequential/round assertions; 6,400 stale claims rejected, 100 first claims accepted, 6,300 duplicates rejected in 100 four-worker rounds. Added Java and Kotlin JUnit tests for turn ownership, bounded reservation, canonical keys, and evidence classification. Local Android/Kotlin build and physical device execution not verified; CI build and smoke pending at push.

## 9.0.31 — Window-aware Android automation

Independent implementation using the existing accessibility service and Gemini slots. Reviewed SpaceJump (702d5873) and OpenPhoneUse (db3a1075) as design references. No external SDK, provider, APK, model, permissions or new account. Opt in to existing accessibility scroll and windows-changed events. Prefer a directional node action, otherwise use one bounded gesture in the current viewport. A matching directional event in the same package/window provides evidence of motion, not task completion. A gesture with no usable event stays unverified. Native scroll distance is app-controlled. Android versions below 28 lack the directional delta signal.

Revalidate named targets under the task lock, discard old element IDs after scrolling, bound unchanged searches, and recheck the foreground before typing. Preserve existing multi-app routing and active voice cancellation, add Telugu/Tinglish directions and stop phrases, and cancel active tools on manual interruption. Exclude recognized secret fields from the accessibility summary and smart typing, remove notification code extraction and prompt injection in this path, and avoid retrying an uncertain paste. These checks do not redact arbitrary images, all app text or independent user-enabled screen sharing.

Device acceptance pending: verify Android 16 mixed-language scroll, nested lists, app handoff, cancel mid-task, negative commands and a dummy password field. Verify locked-screen restrictions and avoid real payment/credential data during tests.

## 9.0.32 — Internal screens locked

Settings, Memory, Voice enrollment, API, Persona, Permissions, Overlay, Privacy, Hands-free and the other in-app screens are no longer exported. The launcher, widget, accessibility service, notification listener, call screening and boot receiver stay exported. Automatic Android backup is off. No new permission, dependency or signing key.

## 9.0.33 — Telugu voice listening

Live transcription now prefers Telugu and Indian English, with a short vocabulary for everyday commands. When the spoken language is set to Telugu, the reply voice is te-IN. The voice prompt treats Telugu and Tinglish as normal speech and maps common commands without asking for English. No new model, permission or dependency.

## 9.0.34 — Silent self-upgrade

A spoken update or feature add no longer opens the builder and no longer asks for another confirmation when the GitHub key and coding provider are already saved. Tests still have to pass before main is updated. Android's own install screen remains.

## 9.0.35 — Skills, departments, PC lock

The phone can remember a spoken procedure, list it, and run it. Risky saved steps ask once. Departments are roles in this app: voice, screen, PC, skills, upgrade. The PC agent no longer runs a shell, and shutdown or a Python plugin needs an explicit confirm. Slack, meetings, bank cards and a cloud computer are not in the phone app.

## 9.0.36 — Small home bot

A small bot with two eyes wanders on the existing home screen. Welcome, weather, the action row and the voice orb stay. Touches pass through the bot. No new screen, permission or dependency.

## 9.0.37 — Quiet plugin store

The plugin store is a light page with regular-weight type. Titles, tabs, featured cards and install actions are no longer bold cyan blocks. Install, search and the catalog behave as before. The home orb is unchanged.
