#!/bin/bash
# Compiles the download engine (plain Java, no Android) and runs it against a misbehaving local server.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../app/app/src/main/java/com/forgeframe/vantaget"
out="$(mktemp -d)"
javac -nowarn -d "$out" "$src/Task.java" "$src/Log.java" "$src/Http.java" "$src/Downloader.java" "$src/Manager.java" "$here/EngineTest.java" 2>&1 | grep -v "^Picked up\|^Note:" || true
java -Dhttp.nonProxyHosts="localhost|127.*" -cp "$out" com.forgeframe.vantaget.EngineTest 2>&1 | grep -v "^Picked up"
