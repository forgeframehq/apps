#!/bin/bash
# Compile-checks the app's Java in a Claude session, where the APK itself cannot be built.
# It catches what the compiler catches (a wrong method name, a missing import) in seconds, instead of in a
# five-minute round trip through GitHub Actions. It proves nothing about how the app behaves.
#
# Needs a JDK. Fetches two things the first time, into ~/.cache/vanta-get-kit:
#   - android.jar: the Android API to compile against (a public copy kept on GitHub by the Soot project)
#   - geckoview-classes.jar: the browser engine's API, from this repo's "vanta-get-kit" release, which the
#     "Vanta Get - engine kit" workflow fills from Mozilla's package server (not reachable from a session)
# The on-device test (src/androidTest) is not checked: its libraries come from Google's server.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
kit="${VANTA_KIT:-$HOME/.cache/vanta-get-kit}"
mkdir -p "$kit"

if [ ! -s "$kit/android.jar" ]; then
  curl -fsSL -o "$kit/android.jar" "https://raw.githubusercontent.com/Sable/android-platforms/master/android-34/android.jar"
fi
want="$(tr -d '[:space:]' < "$here/../engine.txt")"
if [ ! -s "$kit/geckoview-classes.jar" ] || ! grep -q " $want" "$kit/version.txt" 2>/dev/null; then
  for f in geckoview-classes.jar version.txt; do
    curl -fsSL -o "$kit/$f" "https://github.com/forgeframehq/apps/releases/download/vanta-get-kit/$f"
  done
fi
echo "engine kit: $(cat "$kit/version.txt")"

# Stand-in for the class Android generates from the app's resources.
mkdir -p "$kit/stub/com/forgeframe/vantaget" "$kit/out"
cat > "$kit/stub/com/forgeframe/vantaget/R.java" <<'EOF'
package com.forgeframe.vantaget;
public final class R { public static final class drawable { public static final int ic_stat = 0; } }
EOF

cd "$here/../app/app/src/main"
rm -rf "$kit/out"/*
javac -Xlint:-options -nowarn -proc:none -cp "$kit/android.jar:$kit/geckoview-classes.jar" -d "$kit/out" \
  "$kit/stub/com/forgeframe/vantaget/R.java" $(find java -name '*.java') 2>&1 | grep -v "^Picked up\|^Note:" || true
test "${PIPESTATUS[0]}" -eq 0 && echo "compiles"
