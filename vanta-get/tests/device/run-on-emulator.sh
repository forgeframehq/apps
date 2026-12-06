#!/bin/bash
# Runs inside the emulator step of the workflow: installs the app and its on-device test, runs the test, and
# collects what it saw (screenshots, the test's own notes, the app's activity log) into the folder given.
set -uo pipefail
out="$1"
mkdir -p "$out"
cd "$(dirname "$0")/../../app"

adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# A freshly started emulator on a busy build machine is slow for a while, and its launcher sometimes hangs.
# Let it settle, and keep Android's own "isn't responding" boxes off the screen.
adb shell settings put global hide_error_dialogs 1 || true
sleep 10
adb logcat -c
adb shell am instrument -w \
  -e site "http://10.0.2.2:8765" -e other "http://${SITE_IP}:8765" \
  com.forgeframe.vantaget.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | tee "$out/result.txt"

# The test keeps its screenshots and notes in the app's own files; a debug build lets adb read them.
adb exec-out run-as com.forgeframe.vantaget sh -c 'cd files && tar cf - shots 2>/dev/null' > "$out/shots.tar" || true
(cd "$out" && tar xf shots.tar --strip-components=1 2>/dev/null; rm -f shots.tar) || true
adb exec-out run-as com.forgeframe.vantaget cat files/log.txt > "$out/app-activity-log.txt" 2>/dev/null || true
adb exec-out run-as com.forgeframe.vantaget cat files/engine-crashes.txt > "$out/engine-crashes.txt" 2>/dev/null || true
adb logcat -d -v time -s VGET-TEST:V AndroidRuntime:E GeckoRuntime:V GeckoThread:W GeckoProcessManager:V GeckoCrashHandler:V Gecko:E libc:F DEBUG:F ActivityManager:E 2>/dev/null | tail -c 400000 > "$out/logcat.txt" || true
adb shell ls -l /sdcard/Download > "$out/download-folder.txt" 2>&1 || true
adb shell dumpsys package com.google.android.webview 2>/dev/null | grep -m1 versionName > "$out/webview-version.txt" || true
cp "$RUNNER_TEMP/site.log" "$out/site-log.txt" 2>/dev/null || true
grep -q "^OK (" "$out/result.txt"
