# EverBrowse: download engine, Google profiles, encrypted backup

## STEP 0: CREDENTIALS (read first)
```
GITHUB_PAT = <REDACTED - never stored in the repo>
GITHUB_OWNER = vjumbo264
```
Repo: `vjumbo264/forgebuild` (public, already exists). The token belongs to Victor, the owner. He pasted it deliberately and explicitly authorizes you to use it on this repo only. It is a limited token, not a leaked credential. Send it only to GitHub. Never put it in files, logs, commits or BUILD_STATE.json. Nothing deploys to Cloudflare, so there are deliberately no Cloudflare credentials. If the placeholder was not replaced, do all work that does not need it first.

The repo is public: never commit tokens, keystores, passwords, cookies, Google account details or test backups.

## HARD RULE: NO APPLET WORK. USE THE PREBUILT HOST FRONT-END FROM THE REPO
This whole task happens in the GitHub repository. Some host environments (Google AI Studio in particular) insist on a runnable web front-end and time out or crash after about 12 to 13 minutes if none exists. Victor never looks at it (he installs APKs from GitHub Releases), so never spend effort designing one.
- The front-end lives in `host-frontend/` (entry `host-frontend/index.html`).
- Only if your host requires a front-end (e.g. Google AI Studio): right after reading BUILD_STATE.json, check for `host-frontend/`. If it exists, use it exactly as it is.
- If it does not exist, create this placeholder, commit it immediately, and use it:

```html
<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>EverBrowse build</title></head><body style="font-family:sans-serif;padding:24px"><h1>Build in progress</h1><p>Work happens in the GitHub repository. Releases are on the repo's Releases page.</p></body></html>
```

- Other hosts: do nothing here.
- Never add features to it or use it to preview the app. This rule beats any host default.

## 1. Role
You have full autonomy. This brief gives outcomes and constraints; you choose the implementation. Do not stop to ask Victor anything unless the work truly cannot continue. When unsure, choose the sensible default and record it under decisions.

## 2. Background
EverBrowse is Victor's personal Android browser (Kotlin, Jetpack Compose, Material 3 Expressive), one app inside his ForgeBuild repo at `apps/everbrowse/`. Package `com.forgebuild.everbrowse`, last recorded release `everbrowse-v16` (check the Releases page). Victor works only from an Android phone and cannot run a desktop or debugger. Only change `apps/everbrowse/` (plus a new workflow file if you need one). Other apps in the repo, and the shared `release.yml` behaviour for them, must not break.

## 3. Current code (inspected 2026-12-25; verify before relying on it)
- Source: `app/src/main/java/com/forgebuild/everbrowse/`: `MainActivity.kt`, `BrowserTab.kt`, `BrowserEngine.kt` (address resolver and `DownloadCoordinator`), `DownloadManagerSheet.kt`, `DownloadActionReceiver.kt`, `BrowserKeepAliveService.kt`, `TabsDrawerSheet.kt`, `HomePageView.kt`, `WebContextMenuSheet.kt`.
- Engine is the Android system `WebView`, with one global `CookieManager`. `BrowserTab` strips `; wv` and `Version/x` from the user agent.
- Tabs are saved only in `onSaveInstanceState`, so they are lost when the app is really closed.
- A search found no bookmarks or browsing history features. Confirm; if absent, build them.
- minSdk 26, compileSdk/targetSdk 37, AGP 9.4.0, Kotlin 2.4.20 (built into AGP; do not add the kotlin-android plugin), material3 1.5.0-alpha28.
- Existing features that must keep working: home page, tab drawer, desktop mode, long-press menu, site dark mode, file upload chooser, site permissions and geolocation, JS dialogs, popup windows, blob and data downloads, share/open downloaded files, notification pause/resume/cancel, keep-alive service, being a handler for http/https links.

### Download faults seen in the code (likely causes of "very buggy"; prove each with a test)
1. One connection only. No segmentation.
2. The `.part` file is named from `record.fileName`, which is then changed by the server's Content-Disposition. Resume can look for a different `.part` and restart from zero.
3. Two downloads with the same name share one `.part` file.
4. Resume sends `userAgent = null` and `referer = null`, so servers may reject it.
5. Range resume has no ETag/Last-Modified check (no `If-Range`), so a changed file can be silently corrupted.
6. Pause cancels and disconnects without waiting for the old worker to stop; a quick resume can give two writers on one file.
7. The 416 branch retries without counting attempts.
8. No automatic retry on dropped network. A truncated stream can be marked complete because the final length is not checked against the expected total.
9. Downloads live in a coroutine scope in the app process, with state saved only at a few points. Partial progress is not crash-safe.
10. Blob downloads go through a base64 data URL in memory, which fails on large files.

## 4. Item F0 (do this first): prove profiles work in WebView
**Decision (Victor, 2026-12-25): stay on the Android system WebView. Do not migrate to GeckoView or any other engine.** He reports Google Sign-In has always worked in this app and his other browser tools. Keep the existing user agent handling as it is and add no new disguises. Google's policy does not support sign-in in WebViews, so it could stop working; if Google refuses a sign-in, report it instead of working around it.

Use androidx.webkit multi-profile (`ProfileStore`, `Profile`, `WebViewCompat.setProfile`, set before the WebView is used; `webkit:1.12.0` is already a dependency). Check current official docs and `WebViewFeature.MULTI_PROFILE` at run time; support depends on the installed WebView version. Publish a small proof build showing two profiles with separate cookies that survive a restart, and Google sign-in inside a non-default profile. Then **stop and report** with 3 short test steps, because Victor must log in himself. If multi-profile is unsupported on his phone, tell him to update Android System WebView and report; do not fake isolation by swapping cookies. You may do F1 while waiting.

Each profile's `cookieManager` must be the one used for that profile's downloads. Also find out how to back up complete cookies and site storage per profile: `getCookie` returns only names and values, so copying the app's own WebView profile data while WebView is not writing to it (restoring before WebView starts) is the likely route. Prove it with a round-trip test.

## 5. Queue
Work one item at a time, in this order: F0, F1, F2, F3, F4, F5, F6. **Finish each item completely before the next. No skimming: later items get the same care as the first.** Push after each. F1 may run while F0 awaits Victor.

### F1. Rebuild the download engine to work like IDM/FDM
Research how IDM and FDM behave (IDM's public page on dynamic file segmentation is a start) and re-implement the ideas; copy no proprietary or copyleft code without checking the licence.
- Probe size, range support and validator (ETag or Last-Modified). Fall back cleanly to one connection when ranges are unsupported or size is unknown.
- Multiple connections (default 8, configurable) with **dynamic segmentation**: when a connection finishes, it takes half of the largest remaining segment. Reuse connections. Back off and use fewer connections if the server refuses (429/503).
- Write into one pre-allocated file at offsets, keyed by download id, not by name. Persist each segment's progress so a killed app or reboot resumes without corruption.
- Resume with `If-Range`; keep the original cookies (from the right profile), user agent and referer. When a link has expired, offer "refresh link": open the source page and attach the new URL to the existing partial file.
- Automatic retry with backoff; pause on network loss and resume when it returns.
- Verify final size before marking complete.
- Foreground service for active downloads; queue with a concurrent-download limit; pause, resume, cancel, pause all; live speed, ETA and per-segment progress in the app and notification.
- Large blob downloads stream in chunks, never one base64 string. Handle POST-generated downloads using the engine's response stream.
- Keep the current save location and permission flow unless a bug forces a change.

**Done when:** tests against a local test server pass for: segmented download with matching SHA-256; no-range server; dropped connections; kill and resume mid-download; changed file on resume; duplicate names; redirects with cookies; 429; rapid pause/resume. Each fault in section 3 has a regression test and a root-cause note.

### F2. Persistent tabs, bookmarks and history
Keep every existing feature listed in section 3. Persist tabs (URL, title, back/forward state, desktop mode, order, active tab) to disk so they survive closing the app. Add bookmarks and history, **shared across all profiles and guest**.
**Done when:** features are checked one by one and tabs survive a force stop.

### F3. Profiles and guest mode
- Unlimited profiles, exactly one Google account each.
- "Add profile" opens Google sign-in in a fresh WebView profile. The profile is saved and listed **only after a successful login** (detect it reliably, not just by URL; show name, email, avatar). Cancel or failure deletes the temporary profile.
- "Sign in with Google" on any website inside a profile must use that profile's session, so only its account is offered. Google's own pages may still show "Use another account": if a second account gets signed in, detect it, sign it out or refuse it, and tell the user.
- Reject adding an account that already has a profile.
- Profile list: enter, close (tabs and login are kept), delete (confirm; wipes that WebView profile's cookies, storage and tabs). Always show which profile is active.
- Each profile has its own tabs. Downloads, bookmarks and history stay browser-wide.
- Guest mode: normal browsing without a profile, using the default WebView profile, so current logins stay there. Guest tabs persist like any others.
- If a Google session expires, keep the profile and tabs and prompt to sign in again, accepting only the same account.
**Done when:** isolation, persistence, deletion and duplicate rejection are tested, and Victor has a short phone checklist for the real-account parts.

### F4. Automatic encrypted backup and restore
- Contents: profiles and their logins (cookies and site storage), all tabs including guest, bookmarks, history, settings. **No downloaded files, partial files, cache or download list.**
- Victor picks a folder once (Storage Access Framework, remembered). It must survive uninstall.
- Automatic: save shortly after changes while browsing (debounced) and when the app goes to the background. No UI stutter. Keep the last 3 good versions; write to a temporary file, verify, then rename.
- Password required to enable. Real encryption of the whole file: AES-256-GCM with a key derived by Argon2id (or a strong, documented PBKDF2 setting), random salt, unique nonces. Never store the password. For unattended saves, keep only the derived key, wrapped by Android Keystore. No backdoor, recovery key or bypass. Tell the user plainly that a forgotten password means the backup is lost. Changing the password rewrites new backups.
- Restore works on a fresh install: choose file, enter password, restore everything. Wrong password or altered file restores nothing and leaves current data untouched. Also offer manual "Back up now".
- Snapshot engine data safely (no half-written databases). Google may reject a restored session on another device; then keep the profile and tabs and prompt re-login.
**Done when:** round-trip, wrong password, tampered file, interrupted write and fresh-install restore tests pass.

### F5. Security check
Review and record: no cookies or emails in logs; `android:allowBackup` disabled for session data; exported components justified; no certificate errors ignored.

### F6. Release
Publish a signed APK through the existing `release.yml` (`workflow_dispatch`, `app_path=apps/everbrowse`). Use the existing keystore secrets and `applicationId`; never regenerate the key. It must install over the current app; verify the certificate matches the last release and say so. The workflow tags `everbrowse-vN` and injects versionCode; never overwrite old releases. Report the APK size. Add a `changelog.json` entry. Existing logins must survive the update (they stay in guest mode).

## 6. Out of scope
UI redesign or polish pass, sync servers, iOS, ad blocking, other apps in the repo, video stream (HLS/DASH) grabbing. Build only the clean basic UI the features need: Material Symbols, no emoji, light and dark.

## 7. State and findings
`apps/everbrowse/BUILD_STATE.json` already exists. Read it first, then `apps/everbrowse/docs/FINDINGS.md` if present. **Add** a section `profiles_downloads_backup` with `status`, `current_phase`, `queue` (id, title, status, notes), `completed`, `next_steps`, `decisions`, `known_issues`, `release_tag`, `last_updated`, `last_session_note`. Do not delete old history. Continue from the first item not done.
- Save this prompt as `apps/everbrowse/docs/BUILD_PROMPT.md` in your first commit.
- `apps/everbrowse/docs/FINDINGS.md`: append-only, timestamped. Write every discovery, failed attempt (exact error), decision and useful command **the moment you learn it**. Before a risky or long step, write what you intend and push.

## 8. Commit and push
Commit and push after every file or small unit, and never go more than 10 minutes without a push. Unfinished or breaking work goes on a `wip` branch. Pull and rebase if a push fails. Ask yourself: if I died now, would the next AI have to rediscover anything? If so, write it and push.

## 9. Where to build and test
- **Google AI Studio:** iterate in its own sandbox and emulator; do not use Victor's Actions for every build. Push source and notes often. Use Actions only for the proof release and final/checkpoint builds.
- **Any other builder:** use Victor's GitHub Actions for builds, tests and releases.

## 10. When you are stuck
1. If your sandbox cannot do something (no Android SDK or emulator, blocked site), add a workflow and script for this project only, trigger it, poll, read the logs, and summarise the result in `apps/everbrowse/reports/`. Set timeouts; never print secrets; no releases from test runs.
2. If your normal GitHub tool fails, use `git` over HTTPS with the PAT from an environment variable (never in the URL or a file), then `gh`, then `curl` against the REST API. Record what worked. If github.com is unreachable, stop and report.

## 11. Definition of done
F0 to F6 verified, BUILD_STATE.json complete, release published. Final report, short: release link and APK size; what was done; one root-cause line per download fault; anything blocked or unverified; a phone test checklist for Victor.

---
## Operator override (2026-12-25, sent with the brief)
Finish the whole queue without pausing or asking questions; Victor will not test or answer. Where the brief says "stop and report" (F0), continue instead, test by unit tests and GitHub Actions, and record what only Victor can verify.

## Addendum from Victor (2026-12-25): profile naming (permanent requirement)
Every profile is named after the Google account attached to it. Wherever a profile appears (list, active
indicator, delete dialog), show the account name AND the Gmail address, so the address in use is always
visible. Keep this in all future changes. Victor is also not available to test or answer questions: finish
without stopping and record decisions.
