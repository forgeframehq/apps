#!/bin/bash
# Compile-checks the app's Java in a Claude session, where the APK itself cannot be built.
set -euo pipefail
kit="${VANTA_KIT:-$HOME/.cache/vanta-home-kit}"
mkdir -p "$kit/out"
[ -s "$kit/android.jar" ] || curl -fsSL -m 300 -o "$kit/android.jar" "https://raw.githubusercontent.com/Sable/android-platforms/master/android-34/android.jar"
cd "$(dirname "$0")/../app/app/src/main"
javac -Xlint:-options -nowarn -proc:none -cp "$kit/android.jar" -d "$kit/out" $(find java -name '*.java')
echo compiles
