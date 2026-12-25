# EverBrowse, round 2: everyday browsing, settings, ad blocker, notifications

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
EverBrowse is Victor's personal Android browser (Kotlin, Jetpack Compose, Material 3 Expressive) in `apps/everbrowse/` of his ForgeBuild repo, package `com.forgebuild.everbrowse`. Victor works only from an Android phone. Change only `apps/everbrowse/` (plus a workflow file if needed); other apps and the shared `release.yml` behaviour for them must not break.

**Round 1 has been run and finished.** It was asked for: an IDM/FDM-style segmented download engine; unlimited profiles with one Google account each (androidx.webkit multi-profile), created only after successful Google login, each with its own logins and tabs; guest mode; persistent tabs; bookmarks and history shared across profiles; automatic password-encrypted backup to a user-chosen folder (no files or download list, no bypass); release through `release.yml`. **Do not assume all of this works as described.** Read `apps/everbrowse/BUILD_STATE.json`, `docs/BUILD_PROMPT.md`, `docs/DECISIONS.md` (if present), `docs/FINDINGS.md` in full, then the current code and latest release.

**Standing decisions:** stay on the Android system WebView (no GeckoView or other engine). Keep existing user agent handling and add no new disguises to get past Google's sign-in rules. Downloads, bookmarks, **history, suggestions (including recent and pinned sites) and site permissions are shared** across all profiles and guest. Google logins, cookies and tabs stay per profile.

## 3. Victor's complaints and requests (from using the round 1 app)
- Home screen suggestions are a generic default list without site icons.
- Websites do not reliably match the app's dark or light mode.
- The address bar does not suggest history or searches, and editing the link is awkward.
- After a redirect, or in a tab opened by a link, Back ends up on Home.
- He dislikes the look of the profiles page.
- The app is cluttered; there is no settings page.

## 4. Queue
Do items in order. **Finish each completely (implemented, verified against "Done when", pushed) before the next. No skimming: later items get the same care as the first.** For bugs, find the root cause, add a regression test and record the cause in notes.

### G1. Settings page and decluttering
Add a Settings screen reached from the hamburger menu, grouped clearly. Move rarely used actions and options there (backup and restore, download options, keep-alive and permission setup, About with version, and anything else that crowds menus). Keep daily actions in the menu. It will also hold G6 to G9 options. Nothing may become unreachable.
**Done when:** every previous function is still reachable and settings persist.

### G2. Correct Back behaviour
- After redirects (HTTP 30x, meta refresh, JavaScript redirects), one Back returns to the page the user actually chose before, without bouncing forward again.
- Moving from one site to another and pressing Back returns to the previous site, not Home.
- A tab opened by a link (new window or "open in new tab" then viewed): when it has no history left, Back closes it and returns to the tab that opened it.
- Home is reached only when there is truly nothing earlier. Works after tab restore and for system Back gestures.
**Done when:** tests with local pages cover each redirect type, popup tabs, closed opener, and restored tabs.

### G3. Address bar like Chrome
- Tapping it opens an empty, focused field. Above the suggestions, show the current page (icon, title, link) with a **pencil button** that puts the link into the field for editing, cursor at end, plus copy and share.
- While typing: matches from history and bookmarks (title and URL, ranked by how often and how recently), then online search suggestions for the chosen search engine. Tapping a row opens it; an arrow fills the field without opening.
- Debounce, cancel stale requests, never block typing. Send nothing online for text that looks like a URL or contains credentials. Add a settings switch for online suggestions.
- Settings: view, search, delete items from, and clear history.
**Done when:** each behaviour is tested, including offline and fast typing.

### G4. Home screen: your own sites, with real icons
Replace the generic default list with sites ranked from actual visit frequency and recency (one entry per site). Show each site's real icon (page favicon or touch icon, cached to disk; a letter tile only if none exists). Long press: pin, unpin, reorder pinned, remove. Pinned come first and never drop off. A removed site stays removed until pinned or visited again after history is cleared. With no history, show a short empty hint.
**Done when:** ranking, pinning, removal, persistence and icon caching are tested.

### G5. Websites follow the app theme
Settings: theme System, Light or Dark. Websites must match it, including `prefers-color-scheme`. For sites without a dark theme, use WebView algorithmic darkening. Note: before round 1 the code turned algorithmic darkening off and relied on deprecated force-dark, which does nothing when targeting Android 13+; check what is there now. The app's `isLightTheme` value must reflect the chosen theme. Offer a per-site "do not darken" switch. Apply to every profile, popups and restored tabs without losing page state if possible.
**Done when:** a test page reports the right scheme in both modes and is visibly correct.

### G6. UI scale for websites
A settings slider (about 50% to 200%, default 100%) that scales the whole page layout, not only text. Persists, applies to all tabs and profiles, has Reset, and does not break desktop mode or pinch zoom.
**Done when:** measured layout width changes as expected on test pages.

### G7. Ad blocker
- On/off switch in Settings, on by default. **"Disable ad blocker for this site" toggle in the hamburger menu**, remembered per site, shared across profiles, reloads the page.
- Strong, not a short domain list: EasyList, EasyPrivacy and a popup/annoyance list, network rules with exceptions plus cosmetic hiding, popup and forced-redirect blocking, service worker requests included (each profile has its own controller). Choose a proven engine or parser and check its licence; download lists at runtime, cache them, update automatically, keep a last good copy.
- Matching must be fast and off the main thread; measure page load and memory with it on and off.
- Never break sign-in or downloads.
- No blocker stops every ad; YouTube video ads in particular may get through. Try, test, and report honestly what remains.
**Done when:** unit tests for rule matching and exceptions, test pages for blocking and hiding, and both toggles verified.

### G8. Website notifications
WebView has no built-in web notifications. Provide the Notification API and permission query to pages (for example a document-start script plus a secure web message listener), including iframes rules and HTTPS only.
- A site asks, Victor taps Allow or Block; remembered per site, shared across profiles; editable in Settings. Also list other site permissions there.
- Show real Android notifications with site name and icon while the tab is loaded, including in background (existing keep-alive service). Tap opens that tab in the right profile. Handle Android 13 notification permission.
- Web Push for closed tabs is not expected to work in WebView. Check current docs, state the limit in Settings, and do not fake it.
**Done when:** a test page covers request, allow, block, show, click and revoke.

### G9. Better profiles page
A clean, compact redesign: avatar, name, email, tab count. Sort most recently used first. The most recent carries a **"Last used"** badge; every card shows when it was used ("Used today", "Used 3 days ago", or a date), so the oldest unused one is obvious at the bottom. Show which is active, and the Add, enter, close and delete actions (delete confirmed). Store last-used time; profiles without one show "Not used yet". Guest is shown separately.
**Done when:** ordering and labels are tested with a fake clock.

### G10. Backup covers the new data
Include settings, pinned sites, site permissions, per-site ad and darkening exceptions, search history data and last-used times (icons and filter lists can be re-fetched). Backups made by round 1 must still restore. Never weaken encryption.
**Done when:** old and new round-trip tests pass.

### G11. IDM-style download manager behaviour
First research IDM's documented dialogs and features (file info dialog, categories, refresh download address, duplicate handling) and record what you adopt in FINDINGS. Re-implement behaviour; copy no code or assets. Round 1 was asked for refresh link, pause/resume and segmentation; test what exists first.
- **Dedicated folder** (default `Download/EverBrowse/`) with category subfolders: Compressed, Documents, Music, Video, Images, Programs (incl. APK), Other. Folder changeable in Settings. Do not move or delete existing files without asking.
- **Download prompt before starting**: editable name, size, type, source, category and save location, free-space check; buttons Start, Download later, Cancel. A settings switch can skip the prompt.
- **Duplicates** (same URL or same target name), including unfinished ones: Overwrite (confirm), Add with a numbered name, or Refresh link (attach the new URL to the existing task and continue from where it stopped), or Cancel.
- **Expired or broken links**: "Refresh from browser" opens the original page; the next matching download Victor taps is attached to the old task (confirm if name or size differ). "Edit link" lets him paste a new URL. Keep the right profile's cookies. Resume only after size and validator checks (or comparing overlapping bytes); if the server cannot resume or the file differs, say so and offer restart. Never silently corrupt or discard partial data.
- **Full Downloads page**, not only a bottom sheet: reached from the hamburger menu and notification. Tabs or filters for All, Downloading, Completed, Failed, and by category; search and sort.
- When a download starts, show a short Chrome-like "Download started" bar with **Details**, which opens the page.
- **Selection**: long press to multi-select, Select all, then pause, resume, delete or share. **Every delete asks for confirmation**, with a clear choice "remove from list" or "also delete the file".
**Done when:** tests cover each category, every duplicate choice, expired link then refresh (matching SHA-256), server without resume, multi-select and delete confirmation.

### G12. Better-looking download manager
Round 1's segmented engine is working (Victor's screenshot shows a 500 MB file at 3.0 MB/s with 8 segments). Design the full Downloads page and cards from G11 well, without changing engine behaviour.
What he has now: a dark bottom sheet with a "Downloads" header, count badge, folder and close buttons; an "ACTIVE DOWNLOADS (1)" label; one card with a file icon, file name, "28% • 140.5 MB of 500.0 MB", "3.0 MB/s • 2 min left", a raw text line "Segments: 25% 26% 30% 25% 23% 33% 27% 32%", pause and cancel icons, and a thin progress bar with a large gap and a stray dot at the far end.
Wanted:
- Replace the segment text with a single **segmented progress bar** (IDM style) showing each part's position and fill in the file. Handle dynamic splitting smoothly. Exact per-connection numbers only in an expandable details view.
- A prominent percentage; size, speed and time left aligned on one or two calm lines; long names shortened in the middle, keeping the extension.
- Icon by file type; clear pause/resume and cancel with comfortable touch targets (confirm cancel); clear paused, waiting, failed (with reason and retry) and completed states.
- Completed items compact, with open, share and delete. Friendly empty state. Matching notification.
- Compact, no wasted space, light and dark, no emoji.
**Done when:** screenshots of each state in both themes are saved in `apps/everbrowse/reports/` and checked by you.

### G13. Release
Run all tests and check round 1 features (downloads, profiles, login isolation, tab persistence, backup). Publish a signed APK with `release.yml` (`workflow_dispatch`, `app_path=apps/everbrowse`), same keystore and `applicationId`, so it installs over the current app; verify the certificate matches. New `everbrowse-vN` tag; never overwrite releases. Keep the ABI setup of the last release. Add a `changelog.json` entry.

## 5. Out of scope
Changing engine, sync servers, extensions, video stream grabbing, other apps in the repo, a general UI polish pass beyond the screens named above. Use Material Symbols, no emoji, light and dark.

## 6. State and findings
In `apps/everbrowse/BUILD_STATE.json` **add** a section `round_2` with `status`, `current_phase`, `queue` (G1 to G13: id, title, status, notes), `completed`, `next_steps`, `decisions`, `known_issues`, `release_tag`, `last_updated`, `last_session_note`. Keep old sections. Push it with this prompt saved as `apps/everbrowse/docs/BUILD_PROMPT_ROUND2.md` in your first commit. On restart, read them and FINDINGS.md and continue from the first item not done.

`apps/everbrowse/docs/FINDINGS.md`: append-only, timestamped. Write discoveries, failures with exact errors, decisions and working commands **as soon as you learn them**. Before a risky or long step, write your intent and push.

## 7. Commit and push
Push after every file or small unit, never more than 10 minutes without a push. Unfinished or breaking work goes on a `wip` branch. Pull and rebase if a push fails. If you died now, would the next AI have to rediscover anything? Then write it and push.

## 8. Where to build and test
- **Google AI Studio:** iterate in its own sandbox and emulator, not Victor's Actions for every build; push source and notes often; use Actions for the final or checkpoint release.
- **Any other builder:** use Victor's GitHub Actions for builds, tests and releases.

## 9. When you are stuck
1. If your sandbox cannot do something, add a workflow and script for this project only, trigger it, read the logs, summarise in `apps/everbrowse/reports/`. Set timeouts, print no secrets, create no releases from test runs.
2. If your normal GitHub tool fails, use `git` over HTTPS with the PAT from an environment variable (never in the URL or a file), then `gh`, then `curl` against the REST API. Record what worked. If github.com is unreachable, stop and report.

## 10. Definition of done
G1 to G13 verified and released. Short final report: release link and APK size; what changed; root cause for Back and theme bugs; ads that still get through; notification limits; anything unverified; a short phone test checklist.

## Addendum from Victor (2026-12-26)
### G14. New app icon
The current icon looks very bad. Make a clean, better, premium icon: the normal icon and the tinted (themed/monochrome) icon, so both work properly. Recorded as one of the fixes.

### G15. Files saved as .bin (reported 2026-12-26)
An image download was saved as `.bin` with a random long name. Downloads must get a sensible name and the right extension.
**Done when:** data:, blob:, generic-MIME and extensionless URL cases have regression tests.

### G16. Force dark on unsupported websites (requested 2026-12-26)
A Settings toggle that forces a dark theme on websites without one.

### G17. No reload on profile switch (2026-12-26)
Switching profiles must not refresh or close websites; each profile's tabs stay loaded.

### G18. Address bar keyboard (2026-12-26)
Typing in the address bar must give the keyboard's URL mode, as in Chrome.
