# EverBrowse fix round 4: site permissions, multi-file upload, keyboard covering pages, sign-in crash

## STEP 0: CREDENTIALS (redacted)
GITHUB_PAT = <REDACTED_GITHUB_PAT>
GITHUB_OWNER = vjumbo264

## Summary of Scope
- Keep Android system WebView with androidx.webkit multi-profile (one profile per Google account, plus guest mode).
- Do not switch to GeckoView or a Chromium fork.
- Keep the bottom bar that Victor likes.
- Work in `apps/everbrowse/` on `wip-everbrowse`, release via GitHub Actions with universal + per-ABI APKs, same applicationId & keystore, higher versionCode, new unique tag.

## Queue (P5 first, then in order)
1. **P5. Crash at the end of Google sign-in** (highest priority)
   - Handle both web apps and installed Android apps opening the browser to sign in.
   - Verify/test: custom scheme / `intent:` redirect with no safe handling, popup destroyed inside `window.close` / `onCloseWindow` or reused after destroy, `onCreateWindow` profile mismatch or set after first use, losing `window.opener`, renderer crash without `onRenderProcessGone`, activity recreation/launch from another app with no profile selected.
   - Reproduce with test pages for redirect, popup with `postMessage` then close, and custom-scheme return; return to calling app; never crash on unknown scheme.
   - Add local crash logger (stack trace only, URL queries/tokens/account details stripped) with "Copy last crash report" in Settings.

2. **P1. Multiple file attachments**
   - Honour `MODE_OPEN_MULTIPLE`, accept types, capture (camera/mic), and folder selection if reported.
   - Return every URI in order from `clipData` (falling back to `data`).
   - Always call callback exactly once (null on cancel); survive activity recreation.
   - Test with 3 files via `clipData`, single file, cancel, and reattach after cancel.

3. **P2. Keyboard covers the bottom of the page**
   - While keyboard is open, web content's bottom edge sits exactly at keyboard top (no covered strip, no blank gap).
   - Default: hide bottom bar while keyboard is visible and restore on close.
   - Check `windowSoftInputMode`, edge-to-edge insets, gesture & 3-button nav, portrait & landscape, fullscreen, and every in-app screen with a text field.
   - Automated test with fake IME insets proving content bottom == keyboard top with bar enabled, and normal layout returns afterwards.

4. **P3. All the permissions and web features a normal browser gives sites**
   - Matrix in `docs/WEB_CAPABILITIES.md`: native, app code, JS bridge, or impossible.
   - Implement everything feasible: clipboard read/write (gesture-gated bridge for read), camera, mic, location, protected media (DRM), MIDI, notifications (P4), file upload (P1) & downloads incl. `blob:`/`data:`, fullscreen video, autoplay settings, PiP where feasible, popups/new windows, JS alert/confirm/prompt, HTTP auth, external links (`tel:`, `mailto:`, `intent:`, app links with confirm), Web Share, vibration, motion/orientation sensors, screen wake lock, Passkeys/WebAuthn & Payment Request via androidx.webkit where supported.
   - Per-site Allow/Block remembered and shared across profiles (guest remembers nothing). Settings screen lists sites to change/revoke.
   - Android runtime permissions only when first needed, manifest declarations, permanent denial route to app settings.
   - Origin-gated JS bridges, user gesture for clipboard read, safe iframe handling.
   - Never fake support.

5. **P4. Notifications**
   - Check `notification_fix` / round_2 G8 / round_3 P2. Verify with P3 test page.
   - Keep JS permission state matching stored grant, `new Notification` & `ServiceWorkerRegistration.showNotification` via bridge where possible, Android 13+ `POST_NOTIFICATIONS`.
   - Never return a fake push subscription.

## Release
- Same applicationId and signing keystore (never regenerate), higher versionCode, new unique tag, never overwrite older releases.
- Publish universal and per-ABI APKs.
