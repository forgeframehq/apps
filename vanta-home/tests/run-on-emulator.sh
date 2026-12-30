#!/bin/bash
# Runs inside the emulator step of the workflow. Collects screenshots, notes and memory use into the folder given.
set -uo pipefail
out="$1"; mkdir -p "$out"
cd "$(dirname "$0")/../app"
# The Lenovo Tab M10 Plus (3rd Gen): 1200 x 2000.
adb shell wm size 1200x2000
adb shell wm density 240
adb shell settings put global hide_error_dialogs 1 || true
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
sleep 15
adb logcat -c
adb shell am instrument -w com.forgeframe.vantahome.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | tee "$out/result.txt"
adb exec-out run-as com.forgeframe.vantahome sh -c 'cd files && tar cf - shots 2>/dev/null' > "$out/shots.tar" || true
(cd "$out" && tar xf shots.tar --strip-components=1 2>/dev/null; rm -f shots.tar) || true
adb exec-out run-as com.forgeframe.vantahome cat files/crash.txt > "$out/crash.txt" 2>/dev/null || true
adb shell input keyevent HOME; sleep 5
adb shell dumpsys meminfo com.forgeframe.vantahome > "$out/memory.txt" 2>&1 || true
adb logcat -d -v time AndroidRuntime:E ActivityManager:E ActivityTaskManager:W '*:S' 2>/dev/null | tail -c 100000 > "$out/logcat.txt" || true
grep -q "^OK (" "$out/result.txt"
