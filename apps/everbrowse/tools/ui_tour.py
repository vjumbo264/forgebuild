#!/usr/bin/env python3
"""Photographs every screen and state in light and dark. A step that fails is logged and skipped."""
import functools, os, re, subprocess, threading, time, json
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer

PKG = "com.forgebuild.everbrowse"
OUT = "/tmp/shots"
BASE = "http://10.0.2.2:8000/"

def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace").stdout

def screen():
    adb("shell", "uiautomator", "dump", "/data/local/tmp/ui.xml")
    return adb("shell", "cat", "/data/local/tmp/ui.xml")

def find(label, xml=None):
    for node in re.findall(r"<node [^>]*>", xml or screen()):
        if f'text="{label}"' in node or f'content-desc="{label}"' in node:
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
            return (x1 + x2) // 2, (y1 + y2) // 2

def wait(*labels, seconds=25):
    end = time.time() + seconds
    while time.time() < end:
        xml = screen()
        for label in labels:
            at = find(label, xml)
            if at:
                return at
        other = find("Wait", xml)
        if other:
            adb("shell", "input", "tap", *map(str, other))
        time.sleep(1.5)
    raise RuntimeError("missing " + "/".join(labels) + " in: " + " | ".join(re.findall(r'(?:text|content-desc)="([^"]+)"', screen()))[:600])

def tap(*labels):
    adb("shell", "input", "tap", *map(str, wait(*labels)))
    time.sleep(1.5)

def hold(*labels):
    x, y = map(str, wait(*labels))
    adb("shell", "input", "swipe", x, y, x, y, "1200")
    time.sleep(1.5)

def key(code):
    adb("shell", "input", "keyevent", code)
    time.sleep(1.5)

def swipe_up():
    adb("shell", "input", "swipe", "360", "1200", "360", "400", "300")
    time.sleep(2)

theme = "light"
def shot(name):
    time.sleep(1.2)
    with open(f"{OUT}/{name}-{theme}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)

def settings(extra=None):
    adb("shell", "am", "force-stop", PKG)
    values = {"theme": theme.upper(), **(extra or {})}
    open("/tmp/settings.json", "w").write(json.dumps(values))
    adb("push", "/tmp/settings.json", "/data/local/tmp/settings.json")
    adb("shell", "run-as %s mkdir -p files/browser" % PKG)
    adb("shell", "run-as %s cp /data/local/tmp/settings.json files/browser/settings.json" % PKG)

def start(page=None):
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
    time.sleep(4)
    for label in ("Done", "Not now", "OK"):
        if find(label):
            tap(label)
    if page:
        adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", BASE + page, "-n", PKG + "/.MainActivity")
        time.sleep(4)
        if "alert" not in page and find("OK"):
            tap("OK")

def gallery(name):
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-W", "-n", PKG + "/.GalleryActivity", "--es", "screen", name, "--ez", "dark", str(theme == "dark").lower())
    time.sleep(4)

def step(f):
    # Every step starts from no open tabs, so one page's dialog cannot cover the next step.
    adb("shell", "am", "force-stop", PKG)
    if f.__name__ != "onboarding":
        adb("shell", "run-as %s rm -rf files/browser/tabs" % PKG)
    try:
        f()
        print("NOTE shot", f.__name__, theme, flush=True)
    except Exception as e:
        print("NOTE missed", f.__name__, theme, str(e)[:700], flush=True)

def page(name, body):
    open("/tmp/site/" + name, "w").write('<!doctype html><meta name="viewport" content="width=device-width">' + body)

def onboarding():
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
    time.sleep(4)
    shot("01-onboarding")

def home_empty():
    start()
    shot("02-home-empty")

def toolbar():
    for p in ("a.html", "b.html", "a.html"):
        start(p)
    wait("EVERBROWSE-A")
    shot("03-web-page")

def home():
    start()
    tap("Home page")
    shot("04-home")
    hold("Alpha page", "10.0.2.2")
    shot("05-home-site-menu")
    key("KEYCODE_BACK")

def address():
    start("a.html")
    tap(BASE + "a.html")
    shot("06-address-focused")
    adb("shell", "input", "text", "alp")
    time.sleep(3)
    shot("07-address-suggestions")

def drawer():
    start("a.html")
    tap("Menu and tabs")
    tap("New tab", "New Tab")
    tap("Menu and tabs")
    shot("08-menu-tabs")

def library():
    start("a.html")
    tap("Menu and tabs")
    tap("Bookmarks")
    tap("Bookmark this page", "Add bookmark")
    shot("09-bookmarks")
    tap("History")
    shot("10-history")

def profiles():
    start()
    tap("Menu and tabs")
    tap("Profiles")
    shot("11-profiles-empty")
    tap("Add profile")
    time.sleep(3)
    shot("12-profile-signing-in")
    tap("Cancel")

def profiles_list():
    gallery("profiles")
    shot("13-profiles")
    tap("More for Ada")
    tap("Delete")
    shot("14-profile-delete")

def settings_screen():
    start()
    tap("Menu and tabs")
    tap("Settings")
    shot("15-settings-1")
    for i in (2, 3, 4):
        swipe_up()
        shot(f"15-settings-{i}")

def settings_sub():
    start()
    tap("Menu and tabs")
    tap("Settings")
    for _ in range(8):
        if find("Backup and restore"):
            break
        swipe_up()
    tap("Backup and restore")
    shot("16-backup")

def restore():
    gallery("restore")
    shot("17-restore-password")

def permission():
    start("perm.html")
    tap("ASK-NOTE")
    shot("18-permission")
    tap("Block")

def js_dialog():
    start("alert.html")
    wait("EV-ALERT")
    shot("19-js-dialog")
    tap("OK")

def context_menu():
    start("menu.html")
    hold("HOLD-LINK")
    wait("Open in new tab")
    shot("20-context-menu")
    key("KEYCODE_BACK")

def prompt():
    name = f"evtest-{theme}.bin"
    open("/tmp/site/" + name, "wb").write(os.urandom(2_000_000))
    start(name)
    wait("Start", "Download")
    time.sleep(2)
    shot("21-download-prompt")
    tap("Start", "Download")
    shot("22-download-started")
    time.sleep(4)
    start(name)
    wait("Overwrite")
    shot("23-duplicate")
    tap("Cancel")

def downloads():
    for name, title in (("active", "24-downloads-active"), ("done", "25-downloads-done"), ("empty", "26-downloads-empty")):
        gallery(name)
        shot(title)
    gallery("done")
    hold("holiday-photo.jpg")
    shot("27-downloads-selected")
    tap("Delete")
    shot("28-delete-confirm")
    gallery("active")
    tap("Cancel")
    shot("29-cancel-confirm")

def downloads_detail():
    gallery("detail")
    shot("30-download-connections")
    tap("Connections (8 active)")
    shot("33-connection-list")

def live_download():
    start(f"slow-{theme}.bin")
    tap("Start")
    time.sleep(6)
    tap("Open downloads")
    shot("34-live-segments")
    time.sleep(24)
    shot("35-live-segments-later")
    tap("Connections (8 active)")
    shot("37-live-connections")
    start(f"slow-{theme}.bin")
    wait("Update existing download link")
    shot("36-duplicate-unfinished")
    tap("Update existing download link")
    tap("Open downloads")
    tap("Cancel")
    tap("Cancel download")

def refresh_link():
    gallery("attach")
    shot("31-refresh-link")

def page_error():
    start()
    adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", "http://10.0.2.2:9/none", "-n", PKG + "/.MainActivity")
    time.sleep(6)
    shot("32-page-error")

os.makedirs("/tmp/site", exist_ok=True)
os.makedirs(OUT, exist_ok=True)
# splash.sh runs first and leaves its recordings here.
page("a.html", "<title>Alpha page</title><h1>EVERBROWSE-A</h1><p>A plain test page.</p>")
page("b.html", "<title>Beta page about a much longer subject than fits</title><h1>EVERBROWSE-B</h1>")
page("perm.html", '<title>Notes</title><button style="font-size:30px;padding:30px" onclick="Notification.requestPermission()">ASK-NOTE</button>')
page("alert.html", "<title>Alert</title><script>setTimeout(function(){alert('EV-ALERT')},800)</script>x")
page("menu.html", '<title>Links</title><a style="display:block;font-size:36px;padding:60px 0" href="a.html">HOLD-LINK</a>')
open("/tmp/site/evtest.bin", "wb").write(os.urandom(2_000_000))
class Slow(SimpleHTTPRequestHandler):
    """slow.bin honours ranges and trickles, one part slower, so splits can be photographed."""
    size = 400_000_000
    def do_GET(self):
        if not self.path.startswith("/slow"):
            return super().do_GET()
        m = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        a, b = (int(m[1]), int(m[2]) if m[2] else self.size - 1) if m else (0, self.size - 1)
        self.send_response(206 if m else 200)
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Content-Length", str(b - a + 1))
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("ETag", '"slow1"')
        if m:
            self.send_header("Content-Range", f"bytes {a}-{b}/{self.size}")
        self.end_headers()
        pause = 0.5 if a == 0 else 0.02
        try:
            for at in range(a, b + 1, 16384):
                self.wfile.write(bytes(min(16384, b + 1 - at)))
                time.sleep(pause)
        except OSError:
            pass

server = ThreadingHTTPServer(("0.0.0.0", 8000), functools.partial(Slow, directory="/tmp/site"))
threading.Thread(target=server.serve_forever, daemon=True).start()
adb("shell", "svc", "power", "stayon", "true")
adb("shell", "wm", "size", "720x1560")
adb("shell", "wm", "density", "320")
adb("shell", "wm", "dismiss-keyguard")

for theme in ("light", "dark"):
    adb("shell", "pm", "clear", PKG)
    adb("shell", "rm", "-rf", "/sdcard/Download/EverBrowse")
    settings()
    step(onboarding)
    adb("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
    adb("shell", "appops", "set", PKG, "MANAGE_EXTERNAL_STORAGE", "allow")
    for f in (home_empty, toolbar, home, address, drawer, library, profiles, profiles_list, settings_screen,
              settings_sub, restore, permission, js_dialog, context_menu, prompt, downloads, downloads_detail,
              refresh_link, page_error, live_download):
        step(f)
