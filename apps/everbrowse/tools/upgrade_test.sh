#!/bin/bash
# Existing logins are cookies in the default WebView profile: they must survive the update.
set -e
PKG=com.forgebuild.everbrowse
adb root && adb wait-for-device
cookies() {
  rm -f /tmp/C*
  for f in Cookies Cookies-journal Cookies-wal; do adb pull /data/data/$PKG/app_webview/Default/$f /tmp/$f >/dev/null 2>&1 || true; done
  python3 -c 'import sqlite3;print(" ".join(sorted("%s:%s" % r for r in sqlite3.connect("/tmp/Cookies").execute("select host_key,name from cookies"))))'
}
open_url() { adb shell am start -W -a android.intent.action.VIEW -d "$1" -n $PKG/.MainActivity; }
adb install /tmp/old.apk
open_url https://www.google.com; sleep 25
open_url https://github.com; sleep 25
adb shell input keyevent KEYCODE_HOME; sleep 40
adb shell am force-stop $PKG
before=$(cookies)
echo "NOTE before: $before"
[ -n "$before" ]
adb install -r /tmp/new.apk
adb logcat -c
adb shell am start -W -n $PKG/.MainActivity; sleep 15
adb shell input keyevent KEYCODE_HOME; sleep 35
adb shell am force-stop $PKG
after=$(cookies)
echo "NOTE after: $after"
for c in $before; do case " $after " in *" $c "*) ;; *) echo "NOTE missing cookie $c"; exit 1;; esac; done
if adb logcat -d | grep -A5 "FATAL EXCEPTION" | grep -q $PKG; then adb logcat -d | grep -A30 "FATAL EXCEPTION"; exit 1; fi
adb shell dumpsys package $PKG | grep -m1 versionCode | sed 's/^/NOTE installed /'
echo "NOTE upgrade verified: ${#before} chars of cookie names survived"
