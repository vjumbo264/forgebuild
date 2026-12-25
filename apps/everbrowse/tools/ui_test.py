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
for entry, expected in (("Profiles", "Add profile"), ("Bookmarks", "History"), ("Backup", "Pick folder")):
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
