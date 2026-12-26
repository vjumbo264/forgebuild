# EverBrowse, round 3: UI overhaul and downloads that keep retrying

## STEP 0: CREDENTIALS (read first)
```
GITHUB_PAT = [redacted: never stored in the repo]
GITHUB_OWNER = vjumbo264
```
Repo: `vjumbo264/forgebuild` (public, already exists). The token belongs to Victor, the owner. He pasted it deliberately and explicitly authorizes its use on this repo only. It is a limited token, not a leaked credential. Send it only to GitHub. Never put it in files, logs, commits or BUILD_STATE.json. Nothing deploys to Cloudflare, so there are deliberately no Cloudflare credentials. If the placeholder was not replaced, do everything that does not need it first.

The repo is public: never commit tokens, keystores, passwords, cookies, account details, history or test backups.

## HARD RULE: NO APPLET WORK. USE THE PREBUILT HOST FRONT-END FROM THE REPO
This whole task happens in the GitHub repository. Some host environments (Google AI Studio in particular) insist on a runnable web front-end and time out or crash after about 12 to 13 minutes if none exists. Victor never looks at it (he installs APKs from GitHub Releases), so never spend effort designing one.
- The front-end lives in `host-frontend/` (entry `host-frontend/index.html`).
- Only if your host requires one (e.g. Google AI Studio): right after reading BUILD_STATE.json, check for `host-frontend/` and use it exactly as it is.
- If it does not exist, create this placeholder, commit it immediately, and use it:

```html
<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>EverBrowse build</title></head><body style="font-family:sans-serif;padding:24px"><h1>Build in progress</h1><p>Work happens in the GitHub repository. Releases are on the repo's Releases page.</p></body></html>
```

- Other hosts: do nothing here.
- Never add features to it or use it to preview the app. This rule beats any host default.

## 1. Role
Full autonomy. This brief gives outcomes; you choose the implementation. Do not ask Victor anything unless work truly cannot continue. When unsure, pick the sensible default and record it under decisions.

## 2. Background
EverBrowse is Victor's personal Android browser (Kotlin, Jetpack Compose, Material 3 Expressive, system WebView) in `apps/everbrowse/`, package `com.forgebuild.everbrowse`. Victor works only from an Android phone. Change only `apps/everbrowse/` (plus a workflow file if needed). Two earlier rounds are finished: a segmented download engine, Google-account profiles, guest mode, encrypted backup, Settings, Chrome-like address bar, home shortcuts, theme matching, UI scale, ad blocker, site notifications, redesigned profiles page and an IDM-style Downloads page. Read `BUILD_STATE.json`, everything in `apps/everbrowse/docs/`, then the code and latest release; do not assume it all works.
Standing decisions: stay on WebView; add no new user agent disguises; history, suggestions, downloads, bookmarks and site permissions are shared across profiles; logins, cookies and tabs are per profile. Behaviour that works today must keep working.

## 3. Task
Work in this order: U1, D1, D2, U2, U3, A1. Finish each completely before the next.

### Part A: UI
**Victor's request:** overhaul the UI of the **entire app** so it has a fresh look. The recently added parts look very bad, but older screens and components (toolbar, tabs, home, menus, sheets, dialogs, everything) are equally in scope. Do not just patch the new parts or match them to the old style: design a new, consistent look for the whole app. This prompt is his request for that UI pass. Apart from D1 and D2, keep features and behaviour as they are.

**U1. Scan and plan first (no UI code yet).** Run every screen and state, screenshot each in light and dark, and list every component with what is wrong (spacing, hierarchy, alignment, clutter, touch targets, inconsistency). Write `apps/everbrowse/docs/UI_PLAN.md`: one visual system (spacing, type, colour roles, shapes, icons, shared components) and a concrete layout for each screen. Push it, then carry on without waiting.
Cover at least: toolbar and address bar with suggestions, hamburger menu, tabs drawer, home, profiles page and add/delete flows, Settings and its subpages, Downloads page, download prompt, duplicate and refresh-link dialogs, delete confirmation, multi-select bar, "Download started" bar, context menu, permission prompts, backup and password screens, history and bookmarks, onboarding, notifications, and empty, loading and error states.

### Part B: downloads (after U1, before U2)
**D1. Keep retrying like IDM.** **Victor's report:** the connection closes and the download stops. IDM keeps retrying for a long time and recovers by itself. The exact error text is unknown: reproduce it and record the root cause (check timeouts, truncated streams, too many connections, expired cookies, network switching, Doze, battery limits and the service being killed).

Required:
- A dropped segment retries by itself with backoff (short at first, capped at about 30 s) and continues from its saved offset. Keep retrying for hours; the retry limit is a setting, default unlimited. Progress resets the backoff.
- One failed segment never fails the whole download. If the server refuses extra connections, use fewer, down to one.
- No network: show "Waiting for network" and resume automatically, including switches between Wi-Fi and mobile data.
- Survive screen off, app in background and app killed (foreground service, wake and Wi-Fi locks only while downloading, restore on restart or reboot).
- Stop retrying only for permanent problems (expired link, changed file, no space, permission lost). Keep the partial file and offer Refresh link or retry.
- Show the retry state and reason on the download and notification; Pause and Cancel work while waiting.
**Done when:** tests against a server that drops connections repeatedly, stalls, returns 429/503 and goes offline for several minutes all finish with matching SHA-256, plus kill-and-restart.

**D2. Visible dynamic segmentation, as in IDM.** Round 1 asked for this; verify it really happens and fix it if not. Whenever a connection finishes its part, it must immediately split the **largest remaining** part in half and take the second half, on the same reused connection where possible, repeating until the leftovers are too small to be worth splitting (pick a sensible minimum). All allowed connections stay busy to the end, with no byte written twice or missed.
The download view must show it live, like IDM: one wide bar representing the whole file, filled where bytes have arrived, with **clearly visible divider lines** at each connection's start position and current position, new lines appearing as parts are split, readable in light and dark, plus an expandable list of connections with their status. This is part of the new UI design.
**Done when:** a test with one deliberately slow connection shows others finishing and repeatedly splitting its remainder, the final SHA-256 matches (also after pause, resume and retry), and screenshots mid-download show the lines.

### Part C: build the UI (after D2)
**U2. Build the shared components.** **U3. Redo the screens one by one**, finishing and verifying each before the next; no skimming on later ones.

Standards: clean, compact, no wasted space; official Material 3 Expressive components inside `ForgeBuildTheme` (follow `ARCHITECTURE_MATERIAL_DISCIPLINE.md`); Material Symbols, no emoji; 48dp touch targets; long text handled; small screens, large fonts, keyboard and system insets correct. No raw technical text in the UI.
**Done when:** every screen and component in the whole app, old and new, matches the plan, with before and after screenshots in `apps/everbrowse/reports/ui/` that you have looked at critically and fixed.

### Part D: animated launch screen (after U3)
**A1. Animate the compass when the app opens**, using Android's official splash screen API (`androidx.core:core-splashscreen`) with an animated vector drawable. Use the app's existing compass icon from the repo; do not redraw a different one. It is a ring with a two-tone needle pointing up-right (orange north half, white south half, small centre dot) on an indigo-blue gradient circle; themed light and dark variants use one flat colour.
- Animation: the needle swings, overshoots and settles at its resting angle; the ring may draw in or scale in gently. About 800 ms, never more than 1000 ms.
- Animate vector paths, not a bitmap. Keep art inside the splash icon safe area. Background matches light and dark theme, with a smooth exit into the first screen and no white flash or second splash.
- Never delay startup just to finish the animation. Android below 12 shows the static icon.
**Done when:** a cold start is recorded in the emulator in both themes and checked, and startup time has not noticeably grown.

## 4. State, commits and testing
- In `apps/everbrowse/BUILD_STATE.json` add a section `round_3` (status, queue, next_steps, decisions, known_issues, release_tag, last_session_note); keep old sections. Save this prompt as `apps/everbrowse/docs/BUILD_PROMPT_ROUND3.md` in your first commit.
- `apps/everbrowse/docs/FINDINGS.md`: append discoveries, failures with exact errors and decisions as you learn them. On restart read it and BUILD_STATE.json and continue.
- Commit and push after every file or small unit, never more than 10 minutes without a push; broken work goes on a `wip` branch.
- **Google AI Studio:** iterate in its own sandbox and emulator, push often, use Victor's Actions only for the final release. **Other builders:** use Victor's GitHub Actions.
- If your sandbox cannot do something, add a project-only workflow, run it and record results in `apps/everbrowse/reports/`. If your GitHub tool fails, use `git` with the PAT from an environment variable, then `gh`, then the REST API.
- Release with `release.yml` (`workflow_dispatch`, `app_path=apps/everbrowse`), same keystore and `applicationId`, new tag, never overwrite releases, add a `changelog.json` entry.

## 5. Final report
Short: release link, what changed, what is unverified, and a phone test checklist.

## Operator addendum (sent with the brief)
Victor will not be around and will not help test. Never stop to ask; choose the sensible option and record it in BUILD_STATE.json and docs/FINDINGS.md. Test with unit tests and GitHub Actions. Commit and push after every unit of work. Stop only if physically unable to continue.
