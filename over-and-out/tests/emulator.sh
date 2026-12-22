#!/usr/bin/env bash
# Plays the APK on an Android emulator with real taps and swipes, saving pictures. Coordinates are for a 2400 x 1080 screen; the
# emulator draws without a graphics chip, so it is set to a 1000 x 450 one and they are scaled to fit. Even so it manages
# a frame or so a second, and Android may say that the game isn't responding; the test then taps Wait and
# writes it down.
OUT=$1; APK=$2; P=com.forgeframe.overandout; mkdir -p "$OUT"
awake(){ for n in 1 2 3; do adb shell dumpsys window windows | grep -q "Application Not Responding" || return 0; echo "$(date +%T) not responding, tapped Wait" >> "$OUT/notes.txt"; adb shell input tap 300 280; sleep 4; done; }
shot(){ awake; adb exec-out screencap -p > "$OUT/$1.png"; echo "$(date +%T) $1" >> "$OUT/notes.txt"; }
tap(){ adb shell input tap $(($1*5/12)) $(($2*5/12)); }
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell wm size 450x1000; adb shell wm density 180; adb shell settings put global hide_error_dialogs 0; adb shell settings put system user_rotation 0; sleep 15
adb install -r "$APK" | tee -a "$OUT/notes.txt"; adb logcat -c
adb shell am start -W -n $P/com.godot.game.GodotAppLauncher 2>&1 | tee -a "$OUT/notes.txt" | grep -q Error && adb shell monkey -p $P -c android.intent.category.LAUNCHER 1
sleep 40
adb shell pidof $P > /dev/null || { echo "closed at the first start, starting it again" >> "$OUT/notes.txt"; adb shell am start -W -n $P/com.godot.game.GodotAppLauncher; sleep 40; }
adb shell wm size >> "$OUT/notes.txt"; shot 01_title
tap 618 818; sleep 10; shot 02_settings; tap 130 90; sleep 10
tap 451 658; sleep 12; shot 03_start
for i in $(seq 1 22); do tap $((i % 3 == 0 ? 2205 : 1915)) 810; shot "04_bat_$(printf %02d $i)"; sleep 2; done
tap 2290 90; sleep 5; shot 05_paused; adb shell input keyevent 4; sleep 10; shot 06_back_key
adb shell pidof $P > "$OUT/still-running.txt" && echo "still running" >> "$OUT/notes.txt" || echo "NOT RUNNING" >> "$OUT/notes.txt"
adb logcat -d | grep -iE "godot|overandout|AndroidRuntime|FATAL" > "$OUT/log-all.txt"; (head -60 "$OUT/log-all.txt"; echo ...; tail -100 "$OUT/log-all.txt") > "$OUT/log.txt"; rm "$OUT/log-all.txt"
adb shell dumpsys package $P | grep -E "versionName|versionCode|primaryCpuAbi" >> "$OUT/notes.txt"
