#!/usr/bin/env bash
# Builds the APK without Gradle. Needs: Godot 4.7.2 (GODOT=), its export templates, Android build-tools 35 + platform-tools (ANDROID_HOME=),
# Java 17+, and the signing key (KEYSTORE=, KEYPASS=). The key is NOT in this public repository.
set -euo pipefail
cd "$(dirname "$0")"; OUT=${1:-/tmp/OverAndOut.apk}
JAVA=$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")
CFG=${XDG_CONFIG_HOME:-$HOME/.config}/godot; mkdir -p "$CFG"
printf '[gd_resource type="EditorSettings" format=3]\n\n[resource]\nexport/android/java_sdk_path = "%s"\nexport/android/android_sdk_path = "%s"\n' "$JAVA" "$ANDROID_HOME" > "$CFG/editor_settings-4.7.tres"
export GODOT_ANDROID_KEYSTORE_RELEASE_PATH="$KEYSTORE" GODOT_ANDROID_KEYSTORE_RELEASE_USER=over GODOT_ANDROID_KEYSTORE_RELEASE_PASSWORD="$KEYPASS"
"$GODOT" --headless --path game --import
"$GODOT" --headless --path game --export-release Android "$OUT"
"$ANDROID_HOME"/build-tools/35.0.0/apksigner verify --print-certs "$OUT" | head -2
