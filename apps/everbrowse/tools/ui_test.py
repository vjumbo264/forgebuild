#!/usr/bin/env python3
"""Drives the installed app on the CI emulator: screens open, and a real download completes."""
import hashlib, os, re, subprocess, sys, threading, time, functools
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer

PKG = "com.forgebuild.everbrowse"

def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace").stdout

def awake():
    # The emulator screen timing out makes screenshots pure black and taps vanish.
    adb("shell", "svc", "power", "stayon", "true")
    adb("shell", "settings", "put", "system", "screen_off_timeout", "1800000")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")

def screen():
    adb("shell", "uiautomator", "dump", "/data/local/tmp/ui.xml")
    return adb("shell", "cat", "/data/local/tmp/ui.xml")

def find(label):
    for node in re.findall(r"<node [^>]*>", screen()):
        if f'text="{label}"' in node or f'content-desc="{label}"' in node:
            x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
            return (x1 + x2) // 2, (y1 + y2) // 2

def wait(label, seconds=40):
    end = time.time() + seconds
    while time.time() < end:
        at = find(label)
        if at:
            return at
        # System "isn't responding" dialogs are common on slow CI emulators.
        other = find("Wait")
        if other:
            adb("shell", "input", "tap", *map(str, other))
        time.sleep(2)
    os.makedirs("/tmp/shots", exist_ok=True)
    with open("/tmp/shots/failure.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
    for line in adb("logcat", "-d", "-s", "chromium:*", "cr_*:*", "AndroidRuntime:E").splitlines()[-12:]:
        print("NOTE log", line[:250])
    sys.exit(f"Error: '{label}' not on screen: " + " | ".join(re.findall(r'(?:text|content-desc)="([^"]+)"', screen()))[:1500])

def scroll_to(label):
    w, h = map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1])
    for _ in range(12):
        if find(label):
            return
        adb("shell", "input", "swipe", str(w // 2), str(h * 3 // 4), str(w // 2), str(h // 3), "400")
        time.sleep(2)

def tap(label):
    adb("shell", "input", "tap", *map(str, wait(label)))
    time.sleep(2)

def restart():
    awake()
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
    time.sleep(6)
    for label in ("Skip", "Later", "Not now", "Close", "Dismiss", "Done"):
        if find(label):
            tap(label)

restart()
wait("Guest")
for entry, expected in (("Profiles", "Add profile"), ("Bookmarks", "History"), ("Settings", "Backup and restore")):
    tap("Menu and tabs")
    tap(entry)
    if entry == "Settings":
        scroll_to(expected)
    wait(expected)
    if entry == "Profiles":
        tap("Add profile")
        wait("Signing in to a profile")
        time.sleep(15)
        # Evidence only (needs the internet): what Google shows inside a non-default profile.
        print("NOTE google sign-in page:", " | ".join(t for t in re.findall(r'(?:text|content-desc)="([^"]+)"', screen()))[:600])
        tap("Cancel")
        wait("Guest")
    elif entry == "Settings":
        scroll_to("Backup and restore")
        tap("Backup and restore")
        wait("Pick folder")
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(2)
        # The header has scrolled away, so use the system Back.
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(2)
    else:
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(2)

if "--screens" in sys.argv:
    if PKG in "".join(re.findall(r"FATAL EXCEPTION.*\n.*", adb("logcat", "-d"))):
        sys.exit("Error: app crashed")
    print("screens verified")
    sys.exit(0)

# A real download through WebView, the engine, the service and the public Downloads folder.
os.makedirs("/tmp/site", exist_ok=True)
data = os.urandom(6_000_000)
open("/tmp/site/evtest.bin", "wb").write(data)
server = ThreadingHTTPServer(("0.0.0.0", 8000), functools.partial(SimpleHTTPRequestHandler, directory="/tmp/site"))
threading.Thread(target=server.serve_forever, daemon=True).start()
adb("shell", "appops", "set", PKG, "MANAGE_EXTERNAL_STORAGE", "allow")
adb("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
restart()
adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", "http://10.0.2.2:8000/evtest.bin", "-n", PKG + "/.MainActivity")
want = hashlib.sha256(data).hexdigest()
tap("Start")
wait("Details")
for _ in range(60):
    if adb("shell", "sha256sum", "/sdcard/Download/EverBrowse/Other/evtest.bin").startswith(want):
        print("download verified")
        break
    time.sleep(2)
else:
    sys.exit("Error: download did not complete: " + adb("shell", "ls", "-la", "/sdcard/Download") + screen()[:1500])
# A blob: download larger than one chunk.
open("/tmp/site/blob.html", "w").write("""<script>
var b = new Uint8Array(3000000); for (var i = 0; i < b.length; i++) b[i] = i % 251;
var a = document.createElement('a'); a.href = URL.createObjectURL(new Blob([b])); a.download = 'evblob.bin';
document.documentElement.appendChild(a); setTimeout(function () { a.click(); }, 1000);
</script><p>blob</p>""")
restart()
adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", "http://10.0.2.2:8000/blob.html", "-n", PKG + "/.MainActivity")
blob = hashlib.sha256(bytes(i % 251 for i in range(3000000))).hexdigest()
for _ in range(45):
    # WebView may not pass the download attribute through, so match by content.
    if blob in adb("shell", "find /sdcard/Download -type f -exec sha256sum {} +"):
        print("blob download verified")
        break
    time.sleep(2)
else:
    sys.exit("Error: blob download did not complete: " + adb("shell", "ls", "-la", "/sdcard/Download"))
if PKG in "".join(re.findall(r"FATAL EXCEPTION.*\n.*", adb("logcat", "-d"))):
    sys.exit("Error: app crashed")

# Existing features, one by one (debug build, local pages).
def page(name, body):
    open("/tmp/site/" + name, "w").write('<meta name="viewport" content="width=device-width">' + body)
def view(name):
    restart()
    adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", "http://10.0.2.2:8000/" + name, "-n", PKG + "/.MainActivity")
    time.sleep(6)
def passed(what):
    print("NOTE verified:", what)

page("tab.html", "<title>evtab</title><h1>PERSISTED-PAGE</h1>")
view("tab.html")
wait("PERSISTED-PAGE")
adb("shell", "input", "keyevent", "KEYCODE_HOME")
time.sleep(3)
restart()
wait("PERSISTED-PAGE")
passed("tab shown again after force stop")

page("live.html", '<div id="d" style="font-size:40px"></div><script>document.getElementById("d").textContent="LIVE-"+Math.floor(Math.random()*1e9)</script>')
view("live.html")
def token():
    for _ in range(10):
        found = re.search(r"LIVE-\d+", screen())
        if found:
            return found.group(0)
        time.sleep(2)
    sys.exit("Error: live page not shown")
before = token()
tap("Menu and tabs")
tap("Profiles")
tap("Add profile")
wait("Signing in to a profile")
tap("Cancel")
time.sleep(3)
if token() != before:
    sys.exit("Error: the page was reloaded by a profile switch")
passed("profile switch keeps pages loaded")

tap("http://10.0.2.2:8000/live.html")
ime = adb("shell", "dumpsys", "input_method")
if "inputType=0x11" not in ime:
    sys.exit("Error: address bar is not a URL field: " + " ".join(re.findall(r"inputType=\S+", ime))[:200])
passed("URL keyboard on the address bar")
wait("Copy link")
wait("Share")
tap("Edit address")
wait("http://10.0.2.2:8000/live.html")
# Fast typing over the filled link must not lose characters.
adb("shell", "input", "text", "zzquickzz")
wait("http://10.0.2.2:8000/live.htmlzzquickzz")
passed("address bar: current page, edit, fast typing")

page("alert.html", "<script>if (!localStorage.shown) setTimeout(function(){localStorage.shown=1;alert('EV-ALERT')},1500)</script>alert page")
view("alert.html")
wait("EV-ALERT")
tap("OK")
passed("JavaScript dialog")

page("target.html", "<h1>POPUP-TARGET</h1>")
page("popup.html", '<a style="display:block;font-size:40px;padding:60px 0" target="_blank" href="target.html">OPEN-POPUP</a>')
view("popup.html")
tap("OPEN-POPUP")
wait("POPUP-TARGET")
passed("popup window")

page("menu.html", '<a style="display:block;font-size:40px;padding:60px 0" href="target.html">HOLD-LINK</a>')
view("menu.html")
x, y = wait("HOLD-LINK")
adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), "1200")
wait("Open in new tab")
passed("long-press menu")
adb("shell", "input", "keyevent", "KEYCODE_BACK")

page("file.html", '<input type="file" style="font-size:40px">')
view("file.html")
tap("Choose File: No file chosen")
time.sleep(3)
focus = adb("shell", "dumpsys", "activity", "activities")
if not re.search(r"ResumedActivity.*(documentsui|photopicker|providers\.media|intentresolver)", focus):
    sys.exit("Error: file chooser did not open: " + " ".join(re.findall(r"ResumedActivity.*", focus))[:400])
passed("file upload chooser")
adb("shell", "input", "keyevent", "KEYCODE_BACK")

page("data.html", """<script>setTimeout(function(){var a=document.createElement('a');a.href='data:text/plain,evdata';a.download='evdata.txt';document.documentElement.appendChild(a);a.click()},1500)</script>data""")
view("data.html")
for _ in range(20):
    if "evdata" in adb("shell", "find /sdcard/Download -type f -name '*.txt' -exec cat {} +"):
        break
    time.sleep(2)
else:
    sys.exit("Error: data download missing: " + adb("shell", "ls", "-la", "/sdcard/Download") + screen()[:1000])
passed("data: download")

view("tab.html")
tap("Menu and tabs")
tap("Bookmarks")
tap("Bookmark this page")
wait("Remove bookmark")
tap("History")
wait("evtab")
passed("bookmarks and history")

view("tab.html")
tap("Menu and tabs")
wait("Close tabs drawer")
tap("New tab")
passed("tab drawer and new tab")

if PKG in "".join(re.findall(r"FATAL EXCEPTION.*\n.*", adb("logcat", "-d"))):
    sys.exit("Error: app crashed")

# Back behaviour.
def back():
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    time.sleep(3)
def link(to):
    return '<a style="display:block;font-size:40px;padding:60px 0" href="%s">GO-ON</a>' % to

os.makedirs("/tmp/site/moved", exist_ok=True)
page("moved/index.html", "<h1>PAGE-B</h1>")
page("b.html", "<h1>PAGE-B</h1>")
page("meta.html", '<meta http-equiv="refresh" content="0;url=b.html">')
page("js.html", "<script>setTimeout(function(){location.href='b.html'},200)</script>hop")
for name, target in (("meta", "meta.html"), ("script", "js.html"), ("server", "moved"), ("plain", "b.html")):
    page("start-%s.html" % name, "<h1>PAGE-A</h1>" + link(target))
    view("start-%s.html" % name)
    tap("GO-ON")
    wait("PAGE-B")
    time.sleep(3)
    back()
    wait("PAGE-A")
    time.sleep(3)
    wait("PAGE-A")
    passed("one Back after %s navigation" % name)

view("popup.html")
tap("OPEN-POPUP")
wait("POPUP-TARGET")
back()
wait("OPEN-POPUP")
passed("Back closes a link-opened tab")
tap("OPEN-POPUP")
wait("POPUP-TARGET")
adb("shell", "input", "keyevent", "KEYCODE_HOME")
time.sleep(3)
restart()
wait("POPUP-TARGET")
back()
wait("OPEN-POPUP")
passed("opener remembered after restart")

# Websites follow the chosen theme.
page("scheme.html", """<h1 id="s"></h1><script>var q=matchMedia('(prefers-color-scheme: dark)');
function f(){s.textContent=q.matches?'SCHEME-DARK':'SCHEME-LIGHT'}f();q.onchange=f</script>""")
view("scheme.html")
for choice, seen in (("Dark", "SCHEME-DARK"), ("Light", "SCHEME-LIGHT"), ("Dark", "SCHEME-DARK")):
    tap("Menu and tabs")
    tap("Settings")
    tap(choice)
    tap("Back")
    wait(seen)
    adb("shell", "screencap", "-p", "/sdcard/theme-%s.png" % choice)
    passed("website sees " + seen)

if PKG in "".join(re.findall(r"FATAL EXCEPTION.*\n.*", adb("logcat", "-d"))):
    sys.exit("Error: app crashed")

# The tab on screen keeps running while the app is away.
page("live2.html", """<p id="o">TICKING</p><script>var n=0,h=0,t=Date.now();
document.addEventListener('visibilitychange',function(){if(document.hidden)h++});
setInterval(function(){n++;var s=(Date.now()-t)/1000;if(s>25)o.textContent=(h==0&&s-n<6)?'STAYED-LIVE':'WENT-IDLE-'+h+'-'+n},1000)</script>""")
view("live2.html")
adb("shell", "input", "keyevent", "KEYCODE_HOME")
time.sleep(30)
adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
wait("STAYED-LIVE")
passed("active tab stays live in background")

# Website scale: a smaller scale lays the page out wider.
page("width.html", '<div style="font-size:40px" id="w"></div><script>setInterval(function(){w.textContent="W-"+innerWidth},500)</script>')
def settings_json(text):
    adb("shell", "am", "force-stop", PKG)
    open("/tmp/settings.json", "w").write(text)
    adb("push", "/tmp/settings.json", "/data/local/tmp/settings.json")
    adb("shell", "run-as %s cp /data/local/tmp/settings.json files/browser/settings.json" % PKG)
def width():
    view("width.html")
    for _ in range(10):
        found = re.search(r"W-(\d+)", screen())
        if found:
            return int(found.group(1))
        time.sleep(2)
    sys.exit("Error: width page not shown")
widths = {}
for percent in (100, 50, 150):
    settings_json('{"scale":%d}' % percent)
    widths[percent] = width()
if not (1.8 < widths[50] / widths[100] < 2.2 and 0.6 < widths[150] / widths[100] < 0.73):
    sys.exit("Error: scale widths %s" % widths)
passed("website scale widths %s" % widths)
settings_json('{"theme":"DARK"}')

# Darkening: a plain white page must render dark while the app is dark.
page("white.html", '<body style="margin:0"><p>WHITE-PAGE</p></body>')
view("white.html")
wait("WHITE-PAGE")
time.sleep(3)
def brightness():
    awake()
    time.sleep(2)
    raw = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True).stdout
    w, h = int.from_bytes(raw[0:4], "little"), int.from_bytes(raw[4:8], "little")
    head = len(raw) - w * h * 4
    at = head + (int(h * 0.7) * w + w // 2) * 4
    return sum(raw[at:at + 3]) / 3
if brightness() > 100:
    sys.exit("Error: white page was not darkened: %s" % brightness())
passed("plain page darkened in dark theme")
settings_json('{"theme":"LIGHT"}')
view("white.html")
wait("WHITE-PAGE")
time.sleep(3)
if brightness() < 200:
    sys.exit("Error: page dark in light theme: %s" % brightness())
passed("plain page light in light theme")

# Ad blocker: real filter lists, one hidden element and one blocked script.
# Both are generic EasyList rules: /jquery.popunder.js and ##.adsbygoogle-wrapper.
open("/tmp/site/jquery.popunder.js", "w").write("window.adRan = true")
page("ads.html", '''<div class="adsbygoogle-wrapper" style="display:block">AD-TEXT</div><p id="r" style="font-size:40px">wait</p>
<script src="/jquery.popunder.js"></script><script>setTimeout(function(){r.textContent=window.adRan?"AD-RAN":"AD-STOPPED"},1500)</script>''')
adb("logcat", "-c")
restart()
# The first run downloads the lists; wait for the engine to report its rules.
for _ in range(90):
    log = adb("logcat", "-d", "-s", "EVTEST")
    if "adblock rules=" in log:
        break
    time.sleep(2)
else:
    sys.exit("Error: filter lists never loaded: " + log[-1500:])
print("NOTE", [l for l in log.splitlines() if "adblock rules=" in l][-1])
time.sleep(10)
view("ads.html")
wait("AD-STOPPED")
if find("AD-TEXT"):
    sys.exit("Error: ad element not hidden")
mem_on = next((l.strip() for l in adb("shell", "dumpsys", "meminfo", PKG).splitlines() if "TOTAL PSS" in l), "unknown")
print("NOTE adblock-on memory:", mem_on)
passed("ad script blocked and element hidden")
tap("Menu and tabs")
tap("Disable ad blocker for this site")
adb("shell", "input", "keyevent", "KEYCODE_BACK")
wait("AD-RAN")
wait("AD-TEXT")
passed("per-site switch turns blocking off")

# Website notifications: ask, allow, show, tap, block.
page("note.html", '''<p id="s" style="font-size:40px"></p><button style="font-size:40px;padding:40px" onclick="ask()">ASK-NOTE</button>
<script>s.textContent="PERM-"+Notification.permission;
function ask(){Notification.requestPermission().then(function(p){s.textContent="PERM-"+p;
if(p=="granted"){var n=new Notification("EVNOTE-TITLE",{body:"hello"});n.onclick=function(){s.textContent="NOTE-CLICKED"}}})}</script>''')
view("note.html")
wait("PERM-default")
tap("ASK-NOTE")
tap("Allow")
wait("PERM-granted")
time.sleep(2)
if "EVNOTE-TITLE" not in adb("shell", "dumpsys", "notification", "--noredact"):
    sys.exit("Error: notification not posted")
passed("website notification shown")
adb("shell", "cmd", "statusbar", "expand-notifications")
wait("EVNOTE-TITLE")
time.sleep(3)  # let the shade finish animating before reading the position
shade = screen()
at = find("EVNOTE-TITLE")
print("NOTE shade tap at", at, " | ".join(re.findall(r'(?:text|content-desc)="([^"]+)"', shade))[:500], flush=True)
tap("EVNOTE-TITLE")
time.sleep(3)
print("NOTE after tap:", " | ".join(re.findall(r'(?:text|content-desc)="([^"]+)"', screen()))[:500], flush=True)
for line in adb("logcat", "-d").splitlines():
    if "ebnote" in line or ("note " in line and "EVTEST" in line) or "Background activity" in line:
        print("NOTE log", line[:600], flush=True)
for _ in range(10):
    if find("NOTE-CLICKED"):
        break
    time.sleep(2)
else:
    log = adb("shell", "logcat", "-d", "-s", "EVTEST")
    sys.exit("Error: notification tap lost: " + " | ".join(l for l in log.splitlines() if "note " in l)[-900:])
passed("notification tap reaches the page")

# Home shows visited sites; remove one.
restart()
tap("Menu and tabs")
tap("New tab")
wait("10.0.2.2")
x, y = wait("10.0.2.2")
adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), "1200")
tap("Pin")
x, y = wait("10.0.2.2")
adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), "1200")
wait("Unpin")
tap("Remove")
if find("10.0.2.2"):
    sys.exit("Error: removed site still on Home")
passed("home site pin and remove")

if PKG in "".join(re.findall(r"FATAL EXCEPTION.*\n.*", adb("logcat", "-d"))):
    sys.exit("Error: app crashed")


# A site asks, and is allowed, inside a profile that is not the guest one.
other = ThreadingHTTPServer(("0.0.0.0", 8001), functools.partial(SimpleHTTPRequestHandler, directory="/tmp/site"))
threading.Thread(target=other.serve_forever, daemon=True).start()
restart()
tap("Menu and tabs")
tap("Profiles")
tap("Add profile")
wait("Signing in to a profile")
adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", "http://10.0.2.2:8001/note.html", "-n", PKG + "/.MainActivity")
wait("PERM-default")
wait("Signing in to a profile")
tap("ASK-NOTE")
tap("Allow")
wait("PERM-granted")
passed("site permission prompt works in a second profile")
tap("Cancel")

# Downloads: duplicate gets a numbered name; deleting always asks, and can keep or remove the file.
def files():
    return adb("shell", "find /sdcard/Download/EverBrowse/Other -type f")
view("evtest.bin")
wait("Add with a numbered name")
tap("Add with a numbered name")
for _ in range(60):
    if adb("shell", "sha256sum '/sdcard/Download/EverBrowse/Other/evtest (2).bin'").startswith(want):
        break
    time.sleep(2)
else:
    sys.exit("Error: numbered duplicate missing: " + files())
passed("duplicate saved with a numbered name")

view("evtest.bin")
wait("Add with a numbered name")
tap("Cancel")
time.sleep(3)
if "evtest (3)" in files():
    sys.exit("Error: cancelled duplicate was saved: " + files())
view("evtest.bin")
wait("Overwrite")
tap("Overwrite")
wait("Overwrite deletes the earlier file and its progress. Tap Overwrite again to confirm.")
tap("Overwrite")
time.sleep(8)
for _ in range(60):
    if adb("shell", "sha256sum /sdcard/Download/EverBrowse/Other/evtest.bin").startswith(want):
        break
    time.sleep(2)
else:
    sys.exit("Error: overwrite did not finish: " + files())
if "evtest (2).bin" not in files() or "evtest (3)" in files():
    sys.exit("Error: overwrite touched the wrong files: " + files())
passed("duplicate cancel and overwrite")
restart()
tap("Menu and tabs")
tap("Downloads")
x, y = wait("evtest (2).bin")
adb("shell", "input", "swipe", str(x), str(y), str(x), str(y), "1200")
wait("1 selected")
tap("Select all")
tap("Delete")
wait("Also delete the file")
tap("Keep")
if "evtest (2).bin" not in files():
    sys.exit("Error: file lost without confirmation")
tap("Delete")
tap("Also delete the file")
time.sleep(3)
if "evtest" in files():
    sys.exit("Error: files not deleted: " + files())
wait("No downloads yet")
passed("multi-select and confirmed delete")

# The global ad blocker switch.
settings_json('{"adblock":false}')
view("ads.html")
wait("AD-RAN")
wait("AD-TEXT")
mem_off = next((l.strip() for l in adb("shell", "dumpsys", "meminfo", PKG).splitlines() if "TOTAL PSS" in l), "unknown")
print("NOTE adblock-off memory:", mem_off)
passed("global ad blocker switch off")

# Website sees navigator.onLine accurately while connected.
page("online.html", '<p id="on" style="font-size:40px"></p><script>on.textContent=navigator.onLine?"NET-ONLINE":"NET-OFFLINE"</script>')
view("online.html")
wait("NET-ONLINE")
passed("website sees navigator.onLine=true")

# Notifications: revoke in Settings, then block.
settings_json('{}')
restart()
tap("Menu and tabs")
tap("Settings")
scroll_to("Remove")
tap("Remove")
adb("shell", "input", "keyevent", "KEYCODE_BACK")
view("note.html")
wait("PERM-default")
tap("ASK-NOTE")
tap("Block")
wait("PERM-denied")
passed("notification revoke and block")

# A tab opened by a link survives a restart, and Back closes it to show its opener.
page("opener.html", '<a style="font-size:60px" target="_blank" href="/child.html">OPEN-CHILD</a><p>OPENER-PAGE</p>')
page("child.html", '<p style="font-size:60px">CHILD-PAGE</p>')
view("opener.html")
tap("OPEN-CHILD")
wait("CHILD-PAGE")
time.sleep(3)
restart()
wait("CHILD-PAGE")
adb("shell", "input", "keyevent", "KEYCODE_BACK")
wait("OPENER-PAGE")
passed("popup tab Back after restore returns to the opener")

# Screenshots of every state in both themes.
os.makedirs("/tmp/shots", exist_ok=True)
# A phone-sized screen, so the pictures can be judged.
adb("shell", "wm", "size", "1080x2340")
adb("shell", "wm", "density", "420")
for name in ("active", "done", "empty", "profiles"):
    for theme, dark in (("light", "false"), ("dark", "true")):
        adb("shell", "am", "force-stop", PKG)
        adb("shell", "am", "start", "-W", "-n", PKG + "/.GalleryActivity", "--es", "screen", name, "--ez", "dark", dark)
        time.sleep(5)
        with open("/tmp/shots/%s-%s.png" % (name, theme), "wb") as out:
            out.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)
passed("screenshots taken")
