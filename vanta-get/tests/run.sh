#!/bin/bash
# Compiles the plain-Java parts (no Android) and tests them: the download engine against a misbehaving local
# server, and the browser's pop-up rules and history store. "run.sh stress 60" repeats the timing-sensitive
# download cases at random sizes and speeds.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../app/app/src/main/java/com/forgeframe/vantaget"
out="$(mktemp -d)"
javac -nowarn -d "$out" "$src/Task.java" "$src/Log.java" "$src/Http.java" "$src/Downloader.java" "$src/Manager.java" \
  "$src/Pages.java" "$src/Popups.java" "$here/EngineTest.java" "$here/RulesTest.java" 2>&1 | grep -v "^Picked up\|^Note:" || true
if [ "${1:-}" != "stress" ]; then
  java -cp "$out" com.forgeframe.vantaget.RulesTest 2>&1 | grep -v "^Picked up"
fi
java -Dhttp.nonProxyHosts="localhost|127.*" -cp "$out" com.forgeframe.vantaget.EngineTest "$@" 2>&1 | grep -v "^Picked up"
