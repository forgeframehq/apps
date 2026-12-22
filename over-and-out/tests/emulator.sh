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
tap 1200 500; sleep 10; shot 02_menu
tap 1899 669; sleep 10; shot 03_how; tap 540 978; sleep 10; shot 04_how2; tap 200 85; sleep 10
tap 525 585; sleep 10; shot 05_teams; tap 1437 978; sleep 12; shot 06_bat_start
for i in $(seq 1 22); do adb shell input swipe 687 208 625 342 250; shot "07_bat_$(printf %02d $i)"; sleep 2; done
adb shell input keyevent 4; sleep 10; shot 08_back_to_menu
tap 1224 585; sleep 10; tap 1437 978; sleep 25; shot 09_bowl_ready; tap 1050 1010; tap 2175 855
for i in $(seq 1 16); do tap 1900 700; shot "10_bowl_$(printf %02d $i)"; sleep 2; done
adb shell pidof $P > "$OUT/still-running.txt" && echo "still running" >> "$OUT/notes.txt" || echo "NOT RUNNING" >> "$OUT/notes.txt"
adb logcat -d | grep -iE "godot|overandout|AndroidRuntime|FATAL" > "$OUT/log-all.txt"; (head -60 "$OUT/log-all.txt"; echo ...; tail -100 "$OUT/log-all.txt") > "$OUT/log.txt"; rm "$OUT/log-all.txt"
adb shell dumpsys package $P | grep -E "versionName|versionCode|primaryCpuAbi" >> "$OUT/notes.txt"
