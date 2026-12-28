#!/bin/bash
# Fails unless every APK given carries the Play services version tag with its integer resource.
# WebView needs both: without them `new BarcodeDetector().detect()` kills the whole app.
set -euo pipefail
AAPT2=$(find "$ANDROID_HOME/build-tools" -name aapt2 | sort -V | tail -1)
for apk in "$@"; do
  tree=$("$AAPT2" dump xmltree --file AndroidManifest.xml "$apk")
  ref=$(echo "$tree" | grep -A1 '="com.google.android.gms.version"' | grep -oP 'value\([^)]*\)=@\K0x[0-9a-f]+' | head -1 || true)
  [ -n "$ref" ] || { echo "Error: $apk has no com.google.android.gms.version meta-data"; exit 1; }
  res=$("$AAPT2" dump resources "$apk" | grep -A2 "resource $ref " || true)
  echo "$res" | grep -qE '12451000|0x00bdfcb8' || { echo "Error: $apk: $ref is not 12451000: $res"; exit 1; }
  echo "OK $apk: com.google.android.gms.version=@$ref -> $(echo "$res" | tr -s ' \n' ' ')"
done
