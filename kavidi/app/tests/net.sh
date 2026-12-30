#!/bin/bash
# net.sh GODOT BOARD [blitz] : a host and two guests on this computer play two games together, and one guest
# keeps losing its line. All three must see the same games.
cd "$(dirname "$0")/.."
D=$(mktemp -d)
run() { HOME=$D/$1 timeout 280 "$GODOT" --headless --path . res://tests/net.tscn -- --nosplash "${@:2}" >"$D/$1.log" 2>&1; }
GODOT=$1
mkdir -p "$D"/{host,jo,anu}
run host host 3 "$2" $3 &
for i in $(seq 100); do CODE=$(sed -n 's/^CODE \([A-Z]*\) .*/\1/p' "$D/host.log" 2>/dev/null); [ -n "$CODE" ] && break; sleep 0.2; done
echo "room $CODE"
run jo join 127.0.0.1 Jo &
run anu join 127.0.0.1 Anu drop &
wait
grep -hE "^NET|PROBLEM|SCRIPT ERROR|^ +at:.*scripts|^ERROR" "$D"/*.log
grep -h "^END" "$D/host.log"
[ "$(grep -h '^NET.* OK$' "$D"/*.log | wc -l)" = 3 ] && ! grep -q "SCRIPT ERROR" "$D"/*.log &&
  cmp <(grep ^END "$D/host.log") <(grep ^END "$D/jo.log") && cmp <(grep ^END "$D/host.log") <(grep ^END "$D/anu.log") && echo "PHONES OK" || { echo "PHONES FAILED"; exit 1; }
