#!/bin/bash
# emulator.sh APK OUT_DIR : installs the app on the running emulator, opens a game, throws the shells a few
# times and takes pictures. Fails if the app dies or Godot reports a script or shader error.
set -u
OUT=$2; mkdir -p "$OUT"
APP=com.forgeframe.kavidi
adb install -r "$1" || exit 1
adb shell settings put global hide_error_dialogs 1
adb shell settings put secure immersive_mode_confirmations confirmed
adb logcat -c
read -r W H < <(adb shell wm size | tail -1 | sed 's/.*: //' | tr -d '\r' | tr x ' ')
tap() { adb shell input tap $((W * $1 / 100)) $((H * $2 / 100)); }
snap() { adb exec-out screencap -p > "$OUT/$1.png"; }
adb shell monkey -p $APP -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 6;  snap 1-splash
sleep 14; snap 2-title
tap 50 77; sleep 5; snap 3-setup
tap 50 96; sleep 14; snap 4-game      # the emulator draws in software and can take 10 s to open the game
for n in 1 2 3 4 5 6; do
  tap 50 88; sleep 1; snap "5-throw$n"
  sleep 4; tap 50 53; sleep 5
done
snap 6-later
adb shell input keyevent 4; sleep 2; snap 7-back
# a room for several phones: this computer joins it as the second phone
adb shell am force-stop $APP
adb shell monkey -p $APP -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 14
tap 50 90; sleep 3
tap 40 26; sleep 2; adb shell input text Emu; sleep 1; snap 8-friends
tap 50 32; sleep 12; snap 9-room      # without the server the room falls back to its Wi-Fi code after 7 s
adb forward tcp:47777 tcp:47777
timeout 90 python3 "$(dirname "$0")/knock.py" adb shell input tap $((W / 2)) $((H * 96 / 100)) > "$OUT/knock.txt" 2>&1; cat "$OUT/knock.txt"
sleep 12
snap 10-shared-game
adb shell ip addr > "$OUT/addresses.txt" 2>&1
adb logcat -d > "$OUT/logcat.txt"
grep -E "godot|Godot|AndroidRuntime|FATAL" "$OUT/logcat.txt" | tail -200 > "$OUT/godot-log.txt"
if ! adb shell pidof $APP; then echo "The app is no longer running"; exit 1; fi
if grep -E "SCRIPT ERROR|SHADER ERROR|linking failed|failed to compile|Parse Error|FATAL EXCEPTION.*kavidi|Failed loading resource" "$OUT/godot-log.txt"; then exit 1; fi
# the taps are at fixed places: make sure the first ones really opened a game
if cmp -s "$OUT/3-setup.png" "$OUT/5-throw1.png"; then echo "The game did not start"; exit 1; fi
grep "Shells drawn as" "$OUT/godot-log.txt" || { echo "The tray never reported in"; exit 1; }
grep -q "KNOCK OK" "$OUT/knock.txt" || { echo "Nobody could join the room"; exit 1; }
echo "Emulator run OK"
