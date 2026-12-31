# ULTRON permanent cleanup audit

Date: 2026-12-31  
Base: `main` at `06ffc971577ee7a8242091b2d45d40f8bbdaf18a`  
Scope: repository-wide inventory, with the active Android app under `Part 17/`.

## Executive result

The repository is not ready for a safe bulk delete. The current active app still contains confirmed THOR-facing identity text in prompts, notifications, wake responses and UI status messages. The root README also still advertises THOR as the product identity. Separately, Parts 1–16 are historical project snapshots and are linked from the README's project-history section; their age alone is not proof that they are unused.

This audit began as an inventory. The current branch now also applies the confirmed identity cleanup listed below. It does not delete compatibility-sensitive identifiers or unproven code.

## Confirmed cleanup targets

| Location | Evidence | Planned treatment |
|---|---|---|
| `Part 17/app/src/main/java/com/jarvis/assistant/ai/ChatEngine.kt` | System prompt says `You are THOR`; creator text describes THOR edition; notification title is `THOR`. | Replace user-facing identity with ULTRON; keep package identifiers until migration is proven safe. |
| `Part 17/app/src/main/java/com/jarvis/assistant/util/PromptGenerator.kt` | THOR Pro persona, THOR voice identity, THOR creator text and `[THOR_WAKE]` / `చెప్పు మిత్రమా` instructions. | Consolidate to one ULTRON persona and wake contract; remove contradictory friend/butler rules and repeated `మిత్రమా`. |
| `Part 17/app/src/main/java/com/jarvis/assistant/thor/ThorPersonality.kt` | Traits define a friend persona; failure response starts with `మిత్రమా`. | Migrate to ULTRON response style: `ఎస్ బాస్`, `అలాగే బాస్`, and `పూర్తయింది బాస్` where appropriate. Do not add a title to every sentence. |
| `Part 17/app/src/main/java/com/jarvis/assistant/thor/ThorBrain.kt` | Legacy path/class naming and prompt contract. | Audit all callers and tests; rename only as a coordinated refactor, or retain a compatibility facade with no THOR-facing text. |
| `Part 17/app/src/main/java/com/jarvis/assistant/ui/home/MainActivity.kt` | User-visible Toasts say `Start THOR` and `THOR is receiving screen frames`. | Change visible text to ULTRON. |
| `README.md` | Title, install instructions, identity and historical feature copy still call the app THOR and mention old wake phrases. | Rewrite current product/install sections as ULTRON; label historical notes clearly or move them to an archive document. |
| `Part 17/app/src/main/res/values/strings.xml` and other resource files | Legacy resource identifiers and visible strings may remain. | Search every locale and resource reference; change visible text, not resource keys blindly. |

## Applied in this cleanup branch\n\n- Replaced THOR branding in the active voice/chat prompts, creator attribution text, wake response contract, notification channel/title, wake diagnostics, background-service status and permission messages, screen-sharing Toasts and current README product copy.\n- Set the wake response to `ఎస్ బాస్!`; the spoken personality now preserves `Boss` / `బాస్` rather than stripping it.\n- Updated the focused identity tests to cover the new greeting and address behavior.\n- Kept `com.jarvis.assistant`, the internal `thor` package and `ThorBrain` / `ThorPersonality` declarations for now. Their references, persisted data and Android entry points need a complete reference scan before any rename.\n\n## Repository inventory

The recursive Git tree contains 6,463 entries:

- `Part 17`: 786 entries; active Android project according to the root README and the APK workflow.
- `Part 1`–`Part 16`: historical snapshots, each still linked by the root README's project-history table.
- `.github/workflows`: 25 workflows, including the active APK build and separate PC-agent, candidate, and Quant workflows.
- `plugin-store`: 18 entries.
- `quant-backend`: 44 entries.
- `docs`: 4 entries.

The active Android workflow `.github/workflows/build-apk.yml` builds from `Part 17`. Therefore, deleting old parts, Quant files, plugin-store files, or PC-agent assets solely because they are not in the APK's primary source directory is not justified: other workflows, links, artifacts, or features may depend on them.

## Candidates requiring proof before deletion

1. **Legacy Part 1–16 directories.** They look archival, but are linked from README history and may contain source/license provenance. Proposed safe approach: first move or preserve them in a dedicated archive branch/repository and update all links; do not delete in the identity cleanup PR.
2. **Legacy class/package/resource names** such as `com.jarvis.assistant.thor`, `ThorBrain`, `jarvis_*`, and `bg_jarvis_*`. Some may be runtime references, persisted preference keys, Android component names, database identifiers, or update-compatibility surfaces. Search call sites, manifest declarations, reflection, XML references and stored data before renaming.
3. **Gradle PSI source-index task.** `Part 17/app/build.gradle.kts` defines `generateJarvisPsiIndex` and adds its output as an asset. Do not remove the compiler configuration or task until all consumers of the generated asset and the coding-agent workflow are checked.
4. **Dependencies.** Do not remove libraries based on a quick text search. Run Gradle dependency insight, inspect generated bindings and manifest-merger output, and build/test both debug and release variants after each removal batch.
5. **Workflows and backend directories.** Every workflow must be checked for path filters, checkout paths, artifacts, release publishing and cross-workflow dependencies before being disabled or deleted.

## Required verification before a permanent removal

- Search the complete repository for THOR/Thor, old wake phrases, old identity strings, and Telugu/English friend-address variants. Classify each match as user-visible, runtime identifier, historical documentation, test fixture, or attribution.
- Inspect all app source, XML resources, manifest entries, notification channels, widgets, accessibility labels, shortcuts, onboarding and settings screens.
- Build a Kotlin/Java symbol reference index and use compiler/IDE analysis to find declarations with no call sites. Check reflection, dependency injection, serialization, XML, JNI, WorkManager and Android manifest entry points manually.
- Run Android Lint and Gradle dependency analysis; compare APK contents and sizes before/after.
- Run `:app:testDebugUnitTest`, `:app:assembleDebug`, `:app:testReleaseUnitTest`, and `:app:lintVitalRelease`.
- Verify signing-certificate continuity, package ID `com.jarvis.assistant`, versionCode monotonicity, update manifest, recovery APK, and in-app update path. Never remove signing or recovery logic as "unused".
- Inspect the GitHub Actions runs for every affected workflow. No deletion should merge if the relevant build, test, release-validation or native smoke checks fail.

## Proposed cleanup batches

### Batch A — identity and visible text
Replace THOR identity in prompts, wake responses, notifications, Toasts, onboarding, settings and README current sections. Make the spoken Telugu style consistent with ULTRON and the requested Boss acknowledgements. Preserve the Android application ID and compatibility-sensitive storage keys.

### Batch B — safe dead-code removal
Remove only declarations and resources proven unreachable by static reference analysis plus runtime-entry-point review. Remove unused dependencies only after dependency insight and clean debug/release builds.

### Batch C — archive decision
Decide separately whether Parts 1–16 should remain as historical snapshots, be moved to an archive repository, or be deleted after preserving source history and updating README links. This is a repository-maintenance decision, not part of the active APK cleanup.

### Batch D — final release validation
Bump the app versionCode/versionName above the currently published version, build and test, verify signing continuity, then publish through the existing stable-release workflow. Do not overwrite an already published release.

## Safety boundary

No files, workflows, historical parts, dependencies, signing assets, package IDs, database keys or release infrastructure are deleted by this audit. A candidate is not "unused" until its references and Android/runtime entry points have been checked and a clean build/test proves the removal safe.
