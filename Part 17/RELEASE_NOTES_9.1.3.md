# THOR AI 9.1.3

## Fixes
- Keep API credentials exclusively in Android Keystore-backed encrypted preferences. If encrypted storage is unavailable, reads fail closed and writes are rejected instead of writing new secrets in plaintext.
- Migrate legacy plaintext fallback preferences into encrypted storage when the Keystore is available; clear the legacy store only after the encrypted migration commits successfully.
- Extract the Vosk speech model into a staging directory and activate it only after the required model file is present and non-empty.
- Preserve the previous Vosk model if staging or activation fails.

## Compatibility
- Android package remains `com.jarvis.assistant`.
- Android minimum SDK remains 26.
- Version code: 377.
- Version name: 9.1.3.

## AI provider fallback
- No AI provider fallback or model-routing behavior is removed or intentionally changed in this release.
