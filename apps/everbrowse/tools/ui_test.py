#!/usr/bin/env python3
"""Drives the installed app on the CI emulator: screens open, and a real download completes."""
import hashlib, os, re, subprocess, sys, threading, time, functools
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer

PKG = "com.forgebuild.everbrowse"

def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, text=True).stdout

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
    sys.exit(f"Error: '{label}' not on screen: " + " | ".join(re.findall(r'(?:text|content-desc)="([^"]+)"', screen()))[:1500])

def tap(label):
    adb("shell", "input", "tap", *map(str, wait(label)))
    time.sleep(2)

def restart():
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
        tap("Backup and restore")
        wait("Pick folder")
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(2)
        tap("Back")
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
for _ in range(60):
    if adb("shell", "sha256sum", "/sdcard/Download/evtest.bin").startswith(want):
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
    if blob in adb("shell", "sha256sum /sdcard/Download/*"):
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
tap("\u270e Edit address")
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
wait("Open in New Tab")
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
    if "evdata" in adb("shell", "cat /sdcard/Download/* 2>/dev/null | grep -a -o evdata | head -1"):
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
tap("New Tab")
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
