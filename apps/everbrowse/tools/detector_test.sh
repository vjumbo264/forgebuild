#!/bin/bash
# Release (R8) APK on a booted emulator. $1 = image label.
set -u
PKG=com.forgebuild.everbrowse
BT=$(ls -d $ANDROID_HOME/build-tools/* | sort -V | tail -1)
keytool -genkeypair -keystore /tmp/t.jks -storepass android -keypass android -alias t -keyalg RSA -validity 1 -dname CN=test
$BT/apksigner sign --ks /tmp/t.jks --ks-pass pass:android --out /tmp/release.apk app/build/outputs/apk/release/app-release*.apk
adb install /tmp/release.apk || exit 1
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
# Also expose FaceDetector and TextDetector, which sit behind the experimental flag.
adb shell 'echo "_ --enable-experimental-web-platform-features" > /data/local/tmp/webview-command-line'
status=0
python3 tools/detector_test.py "$1" || status=1
if adb shell pm list packages -e com.google.android.gms | grep -qx 'package:com.google.android.gms'; then
  # Custom ROM case: Play services installed but switched off.
  adb shell pm disable-user --user 0 com.google.android.gms
  sleep 5
  python3 tools/detector_test.py "$1-gms-disabled" || status=1
fi
exit $status
