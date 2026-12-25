# EverBrowse findings (append-only)

## 2026-12-25 start
- PAT works against the API and git over HTTPS (credential helper reading an env var).
- Code matches section 3 of the brief. All ten download faults are visible in `BrowserEngine.kt`.
- No bookmarks or history exist (confirmed by reading every source file). Build them.
- No tests exist for this app. Plan: Android-free logic under `everbrowse/core/` with JVM unit tests; emulator tests in a new workflow `everbrowse-tests.yml`.
- Extra risks seen: `EverBrowseBlobBridge` is callable by any web page; `allowBackup` not set (defaults to true); `BootReceiver` exported.
- DECISION (operator override): no stop after F0. No separate proof release: nobody will try it, so an emulator test is the proof. Real Google sign-in stays unverified.
