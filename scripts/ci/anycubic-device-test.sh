#!/usr/bin/env bash
# Runs AnycubicCloudDialogTest on the emulator and keeps its screenshots.
set -euo pipefail
cd "$(dirname "$0")/../.."
package=app.orcinus.shadow.core.ui.test
adb shell settings put global hide_error_dialogs 1
adb install -r "$(find core/ui/build/outputs/apk/androidTest -name '*.apk' | head -1)"
mkdir -p device-test
adb shell am instrument -w "$package/androidx.test.runner.AndroidJUnitRunner" | tee device-test/result.txt
adb pull "/sdcard/Android/data/$package/files/." device-test/ || true
adb logcat -d -s AndroidRuntime:E chromium:W TestRunner:I | tail -300 > device-test/logcat.txt || true
grep -q "^OK (" device-test/result.txt
