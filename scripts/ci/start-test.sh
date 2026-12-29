#!/usr/bin/env bash
# Starts the release APK on the emulator, whose system image translates arm64 code, and checks that it stays up.
set -euo pipefail
package=app.orcinus.shadow.kobra
mkdir -p start-test
adb shell settings put global hide_error_dialogs 1
adb install -r apk/*.apk
adb logcat -c
adb shell am start -W -n "$package/app.orcinus.shadow.MainActivity"
for shot in 1 2 3 4; do
  sleep 30
  adb exec-out screencap -p > "start-test/$shot.png"
done
adb logcat -d | grep -E "AndroidRuntime|DEBUG   :|FATAL|orcinus|Orcinus" | tail -300 > start-test/logcat.txt || true
adb shell ps -A | grep "$package" | tee start-test/processes.txt
grep -q "$package\s*$" start-test/processes.txt
! grep -q "FATAL EXCEPTION" start-test/logcat.txt
