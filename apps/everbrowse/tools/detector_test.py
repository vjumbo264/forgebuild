#!/usr/bin/env python3
"""Runs the shape detection APIs and a popup sign-in round trip inside the installed RELEASE app.

Emulator images are userdebug builds, where WebView exposes DevTools for every app, so the
real R8 APK can be driven over the DevTools protocol on a real https page.
Usage: detector_test.py <label>. Exit code 1 if the app dies or anything misbehaves.
"""
import json, subprocess, sys, time, urllib.request
import websocket  # pip install websocket-client

PKG = "com.forgebuild.everbrowse"
LABEL = sys.argv[1]
NOTES = []

def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace").stdout

def finish(error=None):
    log = adb("logcat", "-d")
    keys = ("FATAL EXCEPTION", "MissingManifestValue", "shape_detection", "UncaughtExceptionException",
            "BarcodeDetect", "FaceDetect", "Google Play services", "GooglePlayServices")
    lines = [l[:900 if "ManifestValueException:" in l else 220] for l in log.splitlines() if any(k in l for k in keys)][:14]
    body = [f"result={'FAIL: ' + error if error else 'PASS'}"] + NOTES + lines
    text = "%0A".join(x.replace("%", "%25").replace("\n", " ") for x in body)
    print(f"::{'error' if error else 'notice'} title=detectors {LABEL}::{text}", flush=True)
    sys.exit(1 if error else 0)

def pid():
    return adb("shell", "pidof", PKG).strip()

def pages():
    with urllib.request.urlopen("http://127.0.0.1:9222/json", timeout=10) as r:
        return [p for p in json.load(r) if p.get("type") == "page"]

def page(match, seconds=60):
    end = time.time() + seconds
    while time.time() < end:
        try:
            for p in pages():
                if match in p.get("url", ""):
                    return p
        except Exception:
            pass
        time.sleep(1)
    finish(f"no page matching {match}; app pid={pid()!r}")

def evaluate(target, expression, gesture=False):
    ws = websocket.create_connection(target["webSocketDebuggerUrl"], timeout=60, suppress_origin=True)
    ws.send(json.dumps({"id": 1, "method": "Runtime.evaluate", "params": {
        "expression": expression, "awaitPromise": True, "returnByValue": True, "userGesture": gesture}}))
    while True:
        msg = json.loads(ws.recv())
        if msg.get("id") == 1:
            ws.close()
            return msg.get("result", {}).get("result", {}).get("value")

DETECT = """(async () => {
  const c = document.createElement('canvas'); c.width = c.height = 200;
  const g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, 200, 200);
  g.fillStyle = '#000'; for (let i = 0; i < 10; i++) g.fillRect(20 * i, 20 * i, 20, 20);
  const out = {secure: isSecureContext};
  const limit = p => Promise.race([p, new Promise(r => setTimeout(() => r('timeout'), 8000))]);
  for (const name of ['BarcodeDetector', 'FaceDetector', 'TextDetector']) {
    if (!(name in window)) { out[name] = 'not exposed'; continue; }
    for (let i = 0; i < 2; i++) {
      try { const r = await limit(new window[name]().detect(c)); out[name] = r === 'timeout' ? r : 'resolved ' + r.length; }
      catch (e) { out[name] = 'rejected ' + e.name + ': ' + e.message; }
    }
  }
  if ('BarcodeDetector' in window) {
    try { out.formats = (await limit(BarcodeDetector.getSupportedFormats())).length; }
    catch (e) { out.formats = 'rejected ' + e.name; }
  }
  return out;
})()"""

NOTES.append("webview " + " ".join(l.strip() for l in adb("shell", "dumpsys", "webviewupdate").splitlines() if "Current WebView" in l))
NOTES.append("gms " + (adb("shell", "pm", "list", "packages", "-e", "com.google.android.gms").strip() or "absent/disabled"))
adb("shell", "am", "force-stop", PKG)
adb("logcat", "-c")
adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", "https://example.com/", "-n", PKG + "/.MainActivity")
time.sleep(8)
first = pid()
if not first:
    finish("app did not start")
adb("forward", "tcp:9222", f"localabstract:webview_devtools_remote_{first}")
target = page("example.com")
# A first launch can show the offline error page for a moment: insist on the real https page.
for _ in range(30):
    state = evaluate(target, "location.protocol + '|' + isSecureContext + '|' + document.title + '|' + document.readyState")
    if state == "https:|true|Example Domain|complete":
        break
    evaluate(target, "setTimeout(() => location.replace('https://example.com/'), 100); 1")
    time.sleep(4)
    target = page("example.com")
else:
    finish(f"test page never loaded: {state}")
try:
    result = evaluate(target, DETECT)
except Exception as e:
    time.sleep(3)
    finish(f"app lost during detect(): {type(e).__name__}; pid {first} -> {pid()!r}")
NOTES.append("detect " + json.dumps(result))
time.sleep(8)
if pid() != first:
    finish(f"app process died after detect(): pid {first} -> {pid()!r}")
google = "com.google.android.webview" in NOTES[0]
if not result or (result.get("BarcodeDetector") == "not exposed") == google:
    finish("expected BarcodeDetector exposed on Google's WebView and hidden elsewhere")

# The shape of an OAuth popup: open another origin, it posts back to its opener and closes itself.
try:
    evaluate(target, "window.__got=null; addEventListener('message', e => window.__got = e.origin + ' ' + e.data);"
                     "window.open('https://example.org/', 'signin'); 1", gesture=True)
    popup = page("example.org")
    time.sleep(3)
    evaluate(popup, "setTimeout(() => { window.opener.postMessage('signed-in', '*'); window.close(); }, 300); 1")
    time.sleep(5)
    got = evaluate(page("example.com"), "window.__got")
    left = [p["url"] for p in pages()]
except Exception as e:
    finish(f"popup round trip failed: {type(e).__name__} {e}; pid {first} -> {pid()!r}")
NOTES.append(f"popup message={got!r} open pages={left}")
if pid() != first or got != "https://example.org signed-in" or any("example.org" in u for u in left):
    finish("popup sign-in round trip did not complete")

# Google's own sign-in page must render in this app (no account is used).
evaluate(page("example.com"), "setTimeout(() => location.href='https://accounts.google.com/', 100); 1")
signin = page("accounts.google.com")
for _ in range(20):
    time.sleep(3)
    if evaluate(signin, "!!document.querySelector('input[type=email]')"):
        break
NOTES.append("google page: " + str(evaluate(signin, "document.title + ' | email field=' + !!document.querySelector('input[type=email]')"
                                             " + ' | blocked=' + /disallowed_useragent|may not be secure/i.test(document.body.innerText)")))
NOTES.append("google inputs: " + str(evaluate(signin, "location.pathname + ' ' + [...document.querySelectorAll('input')]"
                                              ".map(i => i.type + '#' + i.id).join(',')")))
if pid() != first:
    finish("app died on the Google sign-in page")
finish()
