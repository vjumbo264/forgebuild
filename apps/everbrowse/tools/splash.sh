#!/bin/bash
# A1: records a cold start in both themes and compares startup time with the last release.
PKG=com.forgebuild.everbrowse
mkdir -p /tmp/shots
BT=$(ls -d $ANDROID_HOME/build-tools/* | sort -V | tail -1)
keytool -genkeypair -keystore /tmp/t.jks -storepass android -keypass android -alias t -keyalg RSA -validity 1 -dname CN=test
$BT/apksigner sign --ks /tmp/t.jks --ks-pass pass:android --out /tmp/new.apk app/build/outputs/apk/release/app-release*.apk
curl -sL -o /tmp/old.apk https://github.com/vjumbo264/forgebuild/releases/download/everbrowse-v19/app-everbrowse-v19.apk
measure() {
  adb uninstall $PKG >/dev/null 2>&1
  adb install /tmp/$1.apk >/dev/null
  adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 8
  for i in 1 2 3 4 5 6 7; do
    adb shell am force-stop $PKG; sleep 3
    adb shell am start -W -n $PKG/.MainActivity | grep TotalTime | awk '{print $2}'
  done | sort -n | sed -n 4p
}
echo "startup median ms: v19=$(measure old) new=$(measure new)" | tee /tmp/shots/startup.txt
# The emulator action turns animations off; the launch animation needs them on.
for s in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $s 1; done
for theme in no yes; do
  adb shell cmd uimode night $theme
  adb shell am force-stop $PKG; sleep 3
  adb shell screenrecord --time-limit 5 /sdcard/splash.mp4 &
  sleep 1
  adb shell am start -W -n $PKG/.MainActivity >/dev/null
  wait; sleep 1
  adb pull /sdcard/splash.mp4 /tmp/shots/splash-night-$theme.mp4
done
adb shell cmd uimode night no
adb uninstall $PKG
