# MYRA phase 5A — independent Android audio adapter

Version 8.0.59 (212), based on the verified green v8.0.58.

Added thread-confined AudioRecord (16 kHz mono PCM16) and AudioTrack (24 kHz mono PCM16) primitives, optional hardware AEC/NS, non-blocking reads/writes, bounded one-second playback queue, interruption flush and conservative resource-release result. The caller must hold the actual shared microphone lease, obtain user consent, request OS permission, serialize calls on one worker, handle audio focus, and connect the existing transport. No service, microphone, or network session is started by this change. A false release result cannot be treated as proof of handoff.

Nine new JUnit cases cover queue and release accounting. These are added for CI; not claimed run locally. Native audio requires physical testing.

The existing guarded JarvisConversationService implements the Vosk grammar, owner verification, recorder watchdog and teardown; it currently recognizes JARVIS only. Its stop path is not a strict positive resource-release acknowledgement, and the existing AudioRecorder has its own recovery worker. Do not add a second live recorder until the shared runtime adapter and reviewed wake/service changes are implemented. Hey MYRA acoustic recognition, real automatic switching, credentials and end-to-end voice are still pending. This is phase 5A, not completed phase 5. No protected file, plugin, manifest, original voice service, updater or signing changes. No third-party code imported.
