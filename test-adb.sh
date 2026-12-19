#!/usr/bin/env bash
# Unwalled Android — ADB smoke test for the InstaBox Android machine
# (or any device/emulator reachable by adb).
#
# Usage:
#   ./test-adb.sh [path-to-apk] [adb-serial]
#
# What it does, in order, keeping the session short (free-tier run limits):
#   1. waits for device, prints model/android version
#   2. installs the APK (reinstall keeping data)
#   3. launches the app, screenshots home (trending)
#   4. captures logcat filtered to unwalled + AndroidRuntime crashes
#   5. checks the playback service + media session exist
#   6. prints where Music/Unwalled downloads would land
# Manual checks after this (need eyes/ears): tap a trending track, lock
# screen (audio must continue + lock-screen controls), download a track,
# confirm the file appears in Music/Unwalled, airplane-mode offline play.
set -u

APK="${1:-app/build/outputs/apk/debug/app-debug.apk}"
SERIAL="${2:-}"
ADB=(adb)
[ -n "$SERIAL" ] && ADB=(adb -s "$SERIAL")
PKG="app.unwalled"
OUT="adb-test-output"
mkdir -p "$OUT"

echo "== waiting for device =="
"${ADB[@]}" wait-for-device || exit 1
"${ADB[@]}" shell getprop ro.product.model
"${ADB[@]}" shell getprop ro.build.version.release
"${ADB[@]}" shell getprop ro.product.cpu.abi

if [ ! -f "$APK" ]; then
  echo "APK not found: $APK" >&2
  exit 1
fi

echo "== installing $APK =="
"${ADB[@]}" install -r "$APK" || exit 1

echo "== clearing logcat, launching =="
"${ADB[@]}" logcat -c
"${ADB[@]}" shell am start -n "$PKG/.ui.MainActivity"
sleep 6

echo "== screenshot: home =="
"${ADB[@]}" exec-out screencap -p > "$OUT/01-home.png" || echo "screenshot failed"

echo "== process + service state =="
"${ADB[@]}" shell pidof "$PKG" || echo "process not running!"
"${ADB[@]}" shell dumpsys activity services "$PKG" | head -40
"${ADB[@]}" shell dumpsys media_session | grep -A5 -i unwalled | head -30 || true

echo "== logcat (unwalled + crashes) =="
"${ADB[@]}" logcat -d | grep -iE "unwalled|AndroidRuntime|FATAL" | tail -60 \
  | tee "$OUT/logcat.txt"

echo "== downloads dir =="
"${ADB[@]}" shell ls -la /sdcard/Music/Unwalled 2>/dev/null \
  || echo "Music/Unwalled does not exist yet (no download made)"

echo "done. artifacts in $OUT/"
echo "next manual checks: play trending track -> lock screen -> download -> airplane mode play"
