#!/bin/bash
# Each step is its own process, so persistence and restore are real restarts.
set -e
PKG=com.forgebuild.everbrowse
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell dumpsys package com.google.android.webview | grep versionName || true
run() {
  adb shell am force-stop $PKG
  out=$(adb shell am instrument -w -e class $PKG.DeviceTest#$1 $PKG.test/androidx.test.runner.AndroidJUnitRunner)
  echo "$out"
  echo "$out" | grep -q "OK (1 test)"
}
run write
echo "EVTEST files naming p_two after write: $(adb shell "run-as $PKG grep -rl p_two ." | tr '\n' ' ')"
run verify
run backup
adb exec-out run-as $PKG cat files/test.evbk > /tmp/test.evbk
adb shell pm clear $PKG
adb push /tmp/test.evbk /data/local/tmp/test.evbk
adb shell chmod 644 /data/local/tmp/test.evbk
adb shell run-as $PKG mkdir -p files
adb shell run-as $PKG cp /data/local/tmp/test.evbk files/test.evbk
run restore
run verify
run delete
adb logcat -d -s EVTEST
run afterDelete
adb logcat -d -s EVTEST
run listAccountsShape
adb shell am force-stop $PKG
out=$(adb shell am instrument -w -e class $PKG.BackTest $PKG.test/androidx.test.runner.AndroidJUnitRunner)
echo "$out"
echo "$out" | grep -q "OK (1 test)" || { echo "Error: BackTest: $(echo "$out" | head -20)"; exit 1; }

adb shell am force-stop $PKG
out=$(adb shell am instrument -w -e class $PKG.Round4WebTest $PKG.test/androidx.test.runner.AndroidJUnitRunner)
echo "$out"
echo "$out" | grep -q "OK (4 tests)" || { adb logcat -d -s EVTEST | grep IME | tail -20 || true; echo "Error: Round4WebTest: $(echo "$out" | head -40)"; exit 1; }
out=$(adb shell am instrument -w -e class $PKG.GmsMetaDataTest $PKG.test/androidx.test.runner.AndroidJUnitRunner)
echo "$out"
echo "$out" | grep -q "OK (1 test)" || { echo "Error: GmsMetaDataTest: $(echo "$out" | head -20)"; exit 1; }
# Smoke test: the app starts, opens a link, survives a force stop and starts again.
for i in 1 2; do
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity
  sleep 6
  adb shell am start -W -a android.intent.action.VIEW -d https://example.com -n $PKG/.MainActivity
  sleep 8
  adb shell input keyevent KEYCODE_HOME
  sleep 3
done
adb shell run-as $PKG cat files/browser/tabs/guest.json | grep -q example.com
python3 tools/ui_test.py
adb logcat -d -s EVTEST | grep adblock | tail -2 | sed 's/^/NOTE /'
echo "NOTE memory: $(adb shell dumpsys meminfo $PKG | grep -m1 'TOTAL PSS')"
if adb logcat -d | grep -A5 "FATAL EXCEPTION" | grep -q $PKG; then adb logcat -d | grep -A30 "FATAL EXCEPTION"; exit 1; fi
# The shrunk (R8) build, signed with a throwaway key: it must start and open every screen.
BT=$(ls -d $ANDROID_HOME/build-tools/* | sort -V | tail -1)
keytool -genkeypair -keystore /tmp/t.jks -storepass android -keypass android -alias t -keyalg RSA -validity 1 -dname CN=test
$BT/apksigner sign --ks /tmp/t.jks --ks-pass pass:android --out /tmp/release.apk app/build/outputs/apk/release/app-release*.apk
adb uninstall $PKG
adb logcat -c
adb install /tmp/release.apk
python3 tools/ui_test.py --screens
echo "device tests passed"
