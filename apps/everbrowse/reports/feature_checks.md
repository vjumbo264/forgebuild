# Feature checks (run 51859876720, API 35 emulator, commit b00f6c2)
Checked on the emulator: home page, tab drawer and new tab, saved tab after force stop, JavaScript dialog,
popup window, long-press menu, file upload chooser, data and blob downloads, a normal download,
bookmarks and history, http/https links opening the app, multi-profile cookie isolation and persistence,
profile deletion, encrypted backup and fresh-install restore, R8 build opening every screen.

Code kept but NOT automatically checked: desktop mode, site dark mode, site permissions and geolocation,
share/open a downloaded file, notification pause/resume/cancel buttons, keep-alive service after reboot,
refresh of an expired link from the UI (engine side is unit tested), anything needing a real Google account.
