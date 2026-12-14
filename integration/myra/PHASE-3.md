# MYRA phase 3 — isolated Live API transport

Additive independently written Kotlin code. No uploaded third-party code is published. Protocol reference: https://ai.google.dev/api/live (v1beta, realtimeInput.audio instead of deprecated mediaChunks). A caller-provided credential is used in the HTTPS upgrade header and is never stored or logged by the transport.

Implemented: isolated WebSocket session, profile-driven model and voice, setup-before-audio gate, bounded input and output, input/output transcript events, interruption and turn-complete events, timeout and stale-generation handling. The transport does not start recording, play audio, or own any Android service. GoAway is surfaced to the future lifecycle adapter; automatic reconnection is not implemented in this stage.

12 locally executed JVM checks validate the pure transport gate and frame size; they do not test the actual WebSocket client, model availability or Android microphone. Unit test wrapper reruns these in CI. Live protocol compatibility, hardware audio capture/playback, microphone release acknowledgement, mode switching wiring, separate UI, and wake detection remain pending.

v8.0.57 (210) is an additive release of maintained main, not a byte-identical v8.0.48 restore. No original voice, VEELA, plugin, permission, signing or updater files changed. No new third-party source redistributed.
