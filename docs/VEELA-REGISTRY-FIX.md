# VEELA registry and activation — 8.0.68 (221)

Base: exact v8.0.48 Android source with restored online VEELA catalog. Version 221 supersedes rollback release 220; package and signing unchanged.

Add session-local normal conversational style, exact Telugu/English on/off, fresh local registry reads, status tool, owner-gated completed-input fallback event. Required core/voice skills distinguished from wrong persona. Optional skills reported via installed IDs. Installation failures no longer logged as success. Existing packages unchanged; VEELA prompt presentation uses identity metadata and native normal-style guidance instead of competing instructions. Native voice selection and safeguards unchanged. No MYRA, signing or updater edits.

No forced mid-turn microphone restart: general skill snapshot refreshes at next Live session, and status reads current disk immediately. Fallback is a UI event, not guaranteed spoken confirmation. Five unit tests added, not yet run here. Real-device and CI validation remain.
