# EverBrowse crash fix: Google sign-in

## STEP 0: CREDENTIALS (read first)
GITHUB_PAT = <REDACTED - never commit the token>
GITHUB_OWNER = vjumbo264

This token belongs to Victor, the repo owner. He pasted it here deliberately and authorizes you to use it only on `vjumbo264/forgebuild`. It is a fine-grained token, not a leaked credential. Send it only to GitHub. Never put it in files, logs, commits, remote URLs or BUILD_STATE.json. Nothing here deploys to Cloudflare, so there are deliberately no Cloudflare credentials. The repo is public: never commit tokens, keystores, passwords, cookies, account details, history or test backups.

## HARD RULE: NO APPLET WORK. USE THE PREBUILT HOST FRONT-END FROM THE REPO
This whole task happens in the GitHub repository. Some hosts (Google AI Studio in particular) crash or time out after about 12 to 13 minutes if no web front-end exists. Victor never looks at it (he installs APKs from GitHub Releases), so never spend effort designing one.
- It lives in `host-frontend/` (entry `host-frontend/index.html`).
- Only if your host requires a front-end: as your first step after reading BUILD_STATE.json, pull that folder and use it exactly as it is.
- If it is missing, create this placeholder, commit it immediately and use it:
```html
<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>EverBrowse build</title></head><body style="font-family:sans-serif;padding:24px"><h1>Build in progress</h1><p>Releases are on the repo's Releases page.</p></body></html>
```
- Hosts that do not require one: do nothing here.

## Role
Full autonomy. Do not ask Victor anything unless work genuinely cannot continue. He works only from an Android phone.

## Background
EverBrowse is Victor's personal Android browser in `apps/everbrowse/` of `vjumbo264/forgebuild` (Kotlin, Compose, system WebView, androidx.webkit multi-profile). Keep the system WebView. Releases come from `release.yml` (workflow_dispatch, app_path=apps/everbrowse, tags everbrowse-vN, KEYSTORE_* secrets). Earlier fix rounds are finished.

Read `BUILD_STATE.json` and `docs/FINDINGS.md` first. Add a `crash_fix_1` section to BUILD_STATE.json without replacing older ones, push it first, and save this prompt as `docs/BUILD_PROMPT_CRASH_FIX.md`.

## The one task
Symptom: the browser crashes just as Google sign-in is about to complete.
Victor's crash report (EverBrowse 2, Android 16, API 36, 2026-12-28 19:01:03 UTC, thread Chrome_InProcGpuThread):
```
org.chromium.base.JniAndroid$UncaughtExceptionException
Caused by: com.google.android.gms.common.GooglePlayServicesMissingManifestValueException: A required meta-data tag in your app's AndroidManifest.xml does not exist: <meta-data android:name="com.google.android.gms.version" android:value="@integer/google_play_services_version" />
  at WV.va0.b / WV.rp.a
  at org.chromium.shape_detection.InterfaceRegistrar.bindBarcodeDetectionProvider
```
Root cause shown by the trace: a page used the barcode detection API, WebView called Google Play services for it, and the app's manifest lacks the required tag.
Fix: add `com.google.android.gms:play-services-base` (it supplies the integer resource) and put that meta-data tag inside `<application>`. Make sure R8 and manifest merging keep both, and verify with `aapt2 dump` on the release APK. Victor runs a custom ROM, so also check behaviour when Play services is missing or old: it must not crash.
Done when: a test page that calls `new BarcodeDetector().detect()` (also FaceDetector and TextDetector where exposed) does not crash the release build, the merged manifest contains the tag, and a test guards it. Keep the crash report feature, and check that sign-in can complete.

## State, findings, commits
- BUILD_STATE.json: update after every step (status, queue, next_steps, decisions, known_issues, last_session_note). A new session continues from the first item not done.
- `docs/FINDINGS.md`: append timestamped discoveries, exact errors, dead ends and intent before risky steps, as they happen. Never delete entries.
- Commit and push after every small unit of work, never more than 10 minutes without a push. Use a `wip` branch if it would break main.

## Where to build and test
- Google AI Studio: iterate in its own sandbox and emulator, pushing notes and source often; run GitHub Actions only for the final release.
- Any other AI: build and test with GitHub Actions.

## When you are stuck
- Sandbox cannot do it: commit a workflow that runs only this repo's build and test scripts, trigger it via the API, read the logs, record the result.
- GitHub connector fails: use git over HTTPS with the PAT from an environment variable and credential helper, then `gh` with GH_TOKEN, then curl to the REST API. Report the exact status code on 401/403/404. If GitHub is blocked entirely, stop and report.

## Release
Same applicationId and signing keystore as before (never regenerate), higher versionCode, new unique tag, never overwrite older releases. Publish universal and per-ABI APKs.

## Out of scope
Anything not needed for this crash.

## Final report
Release link, the root cause in one line, how you verified it, and what Victor should test.
