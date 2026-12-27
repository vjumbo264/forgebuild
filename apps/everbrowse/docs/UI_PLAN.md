# EverBrowse UI plan (round 3)

Before screenshots: `reports/ui/before/` (light and dark, taken by `tools/ui_tour.py` in CI).

## What is wrong today
| Component | Problems |
|---|---|
| Profile strip ("Guest") | A whole coloured row for one word; looks like an error banner; separate from the bar it belongs to. |
| Toolbar | Five controls in one row leave about 130 dp for the address: the link reads "http://10.0…". Count badge floats over the menu icon. New tab and reload compete with the address. |
| Address suggestions | Current-page actions are a pencil and two bare text buttons; rows are tall; arrow is a rotated back arrow. |
| Menu + tabs drawer | Two jobs in one panel: two big cards, loose switches, the tab list squeezed in the middle, three text buttons and "Close Others" in the footer. |
| Home | Title, second search box identical to the bar, one letter tile ("1" for 10.0.2.2) and a stray text button, all floating. |
| Profiles | Cards of different kinds; Enter/Close text and a bin icon stacked at the right; three lines plus badges plus a button. |
| Delete/cancel/duplicate dialogs | Three text buttons stacked down the right edge; destructive and safe actions look alike. |
| Settings | Flat list, headings barely separate groups, download options hidden inside Backup, text field with "Save" inside. |
| Downloads | Search box, two chip rows cut off at the edge, "Sort: Newest" text button; segment marks are unreadable specks; four text actions for multi-select. |
| Download prompt | Seven lines of "Label: value" including a raw MIME type; buttons stacked. |
| Download started bar | Acceptable, but black slab unrelated to the rest. |
| Context menu | Separate style from other sheets. |
| Permission prompt | Bare host and "use notifications?"; no icon. |
| Backup, password | Red sentence, loose text buttons, sheet cuts off content. |
| History and bookmarks | Text buttons as tabs, "Remove" on every row, a filled button above the search. |
| Keep-alive onboarding | Reappears over pages on every start; dense dialog with tiny subtitles. |
| JS dialogs, storage prompt | Old platform dialogs with teal buttons. |
| Page load error | Raw Chromium page with net:: codes. |
| Empty states | Only Downloads has one. |

## One visual system
- **Colour roles** (dynamic colour through `ForgeBuildTheme`, no hex): `surface` pages; `surfaceContainer` bars; `surfaceContainerLow` grouped cards; `surfaceContainerHighest` input pills; `primary` progress and the main action; `tertiary` live connection positions; `error` only for failure and destructive actions.
- **Type**: `titleLarge` screen title, `titleSmall` group heading (sentence case, muted), `bodyLarge` row title, `bodyMedium` supporting text, `labelSmall` metadata.
- **Spacing**: 4 dp grid; 16 dp screen margin; 8 dp between related, 16 dp between groups. Rows at least 56 dp, targets at least 48 dp.
- **Shapes**: pills for inputs, 20 dp (`largeIncreased`/`large`) grouped cards, 12 dp tiles, 28 dp dialogs and sheets.
- **Icons**: Material Symbols paths in `Glyphs.kt`; no emoji.
- **Shared components** (`ui/Components.kt`): `ScreenScaffold`, `Group`, `Item`, `SwitchItem`, `EmptyState`, `AppDialog` (confirm right and filled, cancel left; three or more choices become full-width choice rows), `AppSheet`, `SiteIcon`, `SearchPill`, `ConnectionBar`.

## Layouts
- **Browser**: top = one address pill across the screen; line 1 link or hint, line 2 always whose session it is ("Guest" or name · Gmail); reload/stop inside at the end; thin progress under it. Bottom = bar with Home, New tab, Tabs (count), Downloads (badge), Menu. The bottom bar hides while typing. A signed-out or signing-in profile adds one compact notice with its action.
- **Suggestions**: current-page card (icon, title, link, then Edit, Copy, Share buttons), then compact rows with a fill arrow.
- **Menu** (sheet): This site group (Desktop site, Block ads here, Darken this site), then Profiles, Bookmarks, History, Downloads, Settings.
- **Tabs** (sheet): header with count and New tab, rows with site icon, title, link, close; active row tinted and outlined; Close other tabs at the end.
- **Home**: compass mark and name, search pill, 4-column site grid in one card, hint when empty, setup notice as a row.
- **Profiles**: full screen; Guest row then profile rows (avatar, name, email, last used · tabs, status chips); tap enters; overflow holds Sign in/Delete; Add profile is the bottom button.
- **Settings**: grouped cards: Appearance, Browsing (ads, suggestions), Downloads (ask, folder, connections, at once, retry limit), Data (history, bookmarks, backup), Permissions (keep-alive, site permissions), About. Subpages: History and bookmarks, Backup, Keep-alive, Site permissions.
- **Downloads**: title bar with search, sort menu, open folder; one scrolling chip row (status, then type). Active item: icon, name, size · speed · time, percent; wide connection bar; state line; pause/resume, cancel, connections toggle. Connection list when expanded. Finished item: one compact row with share and delete. Multi-select replaces the title bar; actions are a bottom toolbar.
- **Connection bar**: whole file; filled where bytes arrived; full-height dark line at every part start; tertiary line with a notch at every current position.
- **Download prompt**: name field, one summary line (size · type · site), where it goes and free space; Start (filled), Download later, Cancel. Duplicate: choice rows (Keep both, Refresh the old link, Replace, Cancel); Replace asks once more.
- **Refresh link, delete, cancel, start over, edit link, permission, JS dialogs, storage access, restore password**: `AppDialog`.
- **Context menu**: `AppSheet` with the link or picture address as header.
- **Backup**: folder row, warning card, password fields, Save; status; Back up now; Restore.
- **Keep-alive**: full page of rows with Allow buttons or a check; shown once at first run, then only from Home notice or Settings.
- **Page error**: icon, "Can’t open this page", plain reason, Try again.
- **Notifications**: download notification says "Retrying: reason" or "Waiting for network", with Pause and Cancel.
