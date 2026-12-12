# JARVIS Plugin Store

Open Settings > Plugins > Plugin Store > Refresh. Review permissions before installing. Restart the Live session to load new tool declarations.

## Skill discovery catalog

This catalog is a snapshot; the live GitHub tree and Plugin Store UI are authoritative for availability. Update the catalog and `index.json` together when publishing, renaming or removing plugins. The official Android store uses `index.json` via raw GitHub when the directory API is unavailable; the manifest contains filenames only (no credentials or external URLs).

- `air_hockey.jva` — Air Hockey (games): Real-physics air hockey against an AI (3 levels), first to 7.
- `bug_hunter.jva` — Bug Hunter (coding): Systematic debugging mode.
- `carrom_pro.jva` — Carrom Pro (games): Real-physics carrom against Jarvis: elastic collisions, fricti
- `daily_planner.jva` — Daily Planner (tools): Plans your day from your tasks.
- `game_2048.jva` — 2048 (games): Swipe to merge tiles (offline).
- `jarvis_feature_discovery.jva` — JARVIS Feature Discovery & Loader v1.1 (coding): Official skill discovery + reviewed native development routing.
- `jarvis_knowledge_discovery.jva` — JARVIS Knowledge Discovery v1.0 (coding): Public knowledge research, scholarly metadata and source checks.
- `jarvis_development_studio.jva` — JARVIS Native Development Studio v1.1 (coding): Voice-first reviewed development and read-only candidate/release status.
- `jarvis_plugin_update_manager.jva` — JARVIS Plugin Update Manager v1.0 (tools): Published skill version checks and opt-in recurring update reports.
- `jarvis_proactive_advisor.jva` — JARVIS Proactive Feature Advisor v1.0 (coding): Recurring feature recommendations via existing scheduler; read-only.
- `jarvis_source_reader.jva` — JARVIS Source Code Reader (coding): Read-only public JARVIS repository source inspection by path o
- `jarvis_voice_interruption.jva` — JARVIS Voice Interruption v1.0 (tools): Short replies and yield on delivered interruption; native audio limits apply.
- `memory_match.jva` — Memory Match (games): Find the 8 animal pairs (offline).
- `pool_clear.jva` — Pool: Clear the Table (games): Real-physics pool with aim guide: pot all 15 balls in the fewe
- `pro_coder.jva` — Pro Coder (coding): High-level coding mode: architecture first, complete runnable 
- `screen_game_buddy.jva` — Screen Game Buddy (games): Play carrom, chess, ludo or any game with Jarvis while sharing
- `snake_game.jva` — Snake (games): Smooth snake with best score and 3 speeds.
- `study_buddy.jva` — Study Buddy (tools): Explains topics simply and quizzes you.
- `tic_tac_toe.jva` — Tic Tac Toe (games): Play against an unbeatable minimax Jarvis (or an easy one).

- `veela_emotional_core.jva` — VEELA Emotional Core X v1.5 (skills): Normal and Romantic Telugu conversation profiles.
- `veela_passion_x.jva` — VEELA Passion X v1.6 (skills): Playful flirting and mature relationship or sexual-health discussion.
- `veela_roleplay_x.jva` — VEELA Roleplay X v1.5 (skills): Fictional scenarios, characters and interactive Telugu storytelling.
- `veela_ultra_voice_x.jva` — VEELA Ultra Voice X v1.6 (skills): Coordinates VEELA modes and requests smooth Telugu speech through the existing voice engine.

- `veela_unbound.jva` — VEELA Unbound v1.0 (skills): Natural Telugu/English conversational style profile.

- `universal_tool_studio_rw.jva` — Universal Tool Studio (tools): AI plugin creator and offline JVA editor.

The four VEELA companion skills share compatible natural-language style preferences with VEELA Unbound while retaining distinct mode ownership, explicit activation, and provider rules. Restart the Live session after updating skills. These are prompt-level profiles, not a native priority controller.

- `veela_unbound_x.jva` — VEELA Unbound X v2.1 (skills): Unified natural dialogue and anti-repetition profile.

Android 8.0.49+: installing any VEELA suite skill enables the single native conversation policy on the selected Girlfriend/Pari persona, and excludes the suite from other personas. Entering/leaving Pari restarts an already-active Live session using the existing restart path; standby remains standby. The four legacy skill files and original Unbound source are preserved. Native policy applies once in chat and Live setup. Typed chat uses the existing last six replies for bounded trigram and pattern hints, without extra provider calls. Live voice has prompt-level variation and existing context only, not a native semantic validator. Refresh the Store and update the APK for the native integration. No external source code, model, new API or permissions are added.

Android 8.0.50 adds separate RAM-only mode/tone and six-response histories for typed chat and Live, explicit Telugu/English mode commands, bounded lexical and common bilingual concept matching, and one optional same-provider rewrite for likely repeated ordinary typed replies. Live checks completed transcripts and reuses state on normal reconnect, without changing audio or injecting extra turns. It cannot retract played audio. Concept matching is heuristic, not a general embedding classifier. A retry uses existing provider quota; no new keys. Persona change, chat clear, and Live stop reset their respective state. Original Unbound v1.0 remains unchanged.

New native Android features require the reviewed candidate and signed APK update workflow. Plugin installation alone does not change native code.
