#!/bin/bash
# Builds the Android app from YOUR OWN PC copy of the game, on Linux, without a Mac.
#   ./build-apk.sh <game.exe> [out.apk]
# The game's executable must have no disc copy protection (the original disc's SafeDisc one is encrypted).
# Needs: java 17+, python3 with capstone and pefile, git, curl, zip/unzip, and
#   NDK          Android NDK r27 or newer
#   SDK          Android SDK with platforms;android-35 and build-tools;35.0.0
#   GHIDRA       Ghidra 11.3 or newer (or FUNCS=functions.json from an earlier run)
# WORK (default ./work, git-ignored) keeps everything derived from the game. Never commit or publish it, or the APK.
# PROFILE= (empty) builds for a program other than Cricket 07, and BUNDLE_AS=package.name puts that program in the
# APK; both are for phone-test/ (never bundle the game).
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
EXE=$(realpath "${1:?usage: build-apk.sh <game.exe> [out.apk]}")
WORK=$(realpath -m "${WORK:-$HERE/work}"); mkdir -p "$WORK"
APK=$(realpath -m "${2:-$WORK/MyCricket07.apk}")
: "${NDK:?set NDK}" "${SDK:?set SDK}"
JOBS=${JOBS:-$(nproc)}
PORT_COMMIT=7faa180f9ea9f35e1cc7310973906a339310e7fa
WGPU_VERSION=v29.0.0.0
SDL_VERSION=2.32.8
BT=$SDK/build-tools/35.0.0; JAR=$SDK/platforms/android-35/android.jar
CC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang
R=$WORK/cricket07-browser

# --- sources
# a new patch means a fresh copy
if [ -d "$R" ] && ! cmp -s "$HERE/port.patch" "$R/.applied.patch"; then rm -rf "$R"; fi
if [ ! -d "$R" ]; then
    git clone -q https://github.com/Dhaiwat10/cricket07-browser "$R.new"
    git -C "$R.new" checkout -q "$PORT_COMMIT"
    git -C "$R.new" apply "$HERE/port.patch"
    cp "$HERE/port.patch" "$R.new/.applied.patch"
    mv "$R.new" "$R"
fi
if [ ! -d "$WORK/wgpu" ]; then
    curl -fsSL -o "$WORK/wgpu.zip" "https://github.com/gfx-rs/wgpu-native/releases/download/$WGPU_VERSION/wgpu-android-aarch64-release.zip"
    unzip -qo "$WORK/wgpu.zip" -d "$WORK/wgpu"
fi
SDL=$WORK/SDL2-$SDL_VERSION
if [ ! -d "$SDL" ]; then
    curl -fsSL "https://github.com/libsdl-org/SDL/releases/download/release-$SDL_VERSION/SDL2-$SDL_VERSION.tar.gz" | tar xz -C "$WORK"
fi
mkdir -p "$WORK/inc"; ln -sfn "$SDL/include" "$WORK/inc/SDL2"

# --- translate the executable to C
if [ -z "${FUNCS:-}" ]; then
    FUNCS=$WORK/functions.json
    [ "$FUNCS" -nt "$EXE" ] || sh "$R/ghidra/export.sh" "$EXE" "$FUNCS"
fi
PROFILE=${PROFILE-$R/profiles/cricket07.h}
PF=(); PATCH=()
if [ -n "$PROFILE" ]; then PF=("-DRC_PROFILE=\"$PROFILE\""); PATCH=(--patches "${PROFILE%.h}.patches.json"); fi
python3 -I "$R/translator/x86toc.py" "$EXE" "$FUNCS" "$WORK/out" --all --per-file 300 "${PATCH[@]}"

# --- compile. -fsigned-char: char is unsigned on ARM Linux and Android, but signed on Windows and on the Mac
# this code was written for.
OBJ=$WORK/obj; mkdir -p "$OBJ/game" "$OBJ/host"
FLAGS=(-O2 -fPIC -fsigned-char -frounding-math -D_GNU_SOURCE -w -I"$R/runtime" -I"$R/host" -I"$WORK/wgpu/include" -I"$WORK/inc")
compile() {   # <source> <object> [flags]: skipped when neither the source nor the flags changed
    local src=$1 obj=$2; shift 2
    local h; h=$( (cat "$src"; echo "$*") | sha1sum | cut -c1-40)
    [ -f "$obj" ] && [ "$(cat "$obj.hash" 2>/dev/null)" = "$h" ] && return 0
    "$CC" "$@" -c "$src" -o "$obj" && echo "$h" > "$obj.hash"
}
export -f compile; export CC
find "$OBJ/game" -name '*.o' | while read -r o; do [ -f "$WORK/out/$(basename "$o" .o).c" ] || rm -f "$o" "$o.hash"; done
printf '%s\0' "$WORK"/out/*.c | xargs -0 -P "$JOBS" -I{} bash -c 'compile "$1" "$2/$(basename "$1" .c).o" "${@:3}"' _ {} "$OBJ/game" "${FLAGS[@]}" -I"$WORK/out"
rm -f "$OBJ"/host/*.o   # quick, and their headers may have changed
for f in "$R"/runtime/{runtime,interp}.c "$R"/host/*.c "$HERE/native/android.c"; do
    extra=(); [ "$(basename "$f")" = main.c ] && extra=(-Dmain=SDL_main)
    compile "$f" "$OBJ/host/$(basename "$f" .c).o" "${FLAGS[@]}" "${PF[@]}" "${extra[@]}"
done
mkdir -p "$WORK/sdl"
"$NDK/ndk-build" -s -j"$JOBS" NDK_PROJECT_PATH="$WORK/sdl" NDK_OUT="$WORK/sdl/obj" NDK_LIBS_OUT="$WORK/sdl/libs" APP_BUILD_SCRIPT="$SDL/Android.mk" APP_ABI=arm64-v8a \
    APP_PLATFORM=android-29 APP_SUPPORT_FLEXIBLE_PAGE_SIZES=true APP_ALLOW_MISSING_DEPS=true APP_MODULES=SDL2
STAGE=$WORK/stage; rm -rf "$STAGE"; mkdir -p "$STAGE/lib/arm64-v8a" "$STAGE/classes" "$STAGE/dex"
L=$STAGE/lib/arm64-v8a
cp "$WORK/sdl/libs/arm64-v8a/libSDL2.so" "$L/"
"$CC" -shared -o "$L/libmain.so" "$OBJ"/host/*.o "$OBJ"/game/*.o "$WORK/wgpu/lib/libwgpu_native.a" -L"$L" -lSDL2 \
    -lz -lm -ldl -llog -landroid -Wl,-z,max-page-size=16384 -Wl,--no-undefined -Wl,-s

# --- package
cp -r "$HERE/res" "$STAGE/res"
[ -n "${LABEL:-}" ] && sed -i "s/>My Cricket 07</>$LABEL</" "$STAGE/res/values/strings.xml"
"$BT/aapt2" compile --dir "$STAGE/res" -o "$STAGE/res.zip"
LINK=()
if [ -n "${BUNDLE_AS:-}" ]; then   # a test program: installs beside the real app, with its executable inside
    mkdir -p "$STAGE/assets"; cp "$EXE" "$STAGE/assets/game.exe"
    LINK=(--rename-manifest-package "$BUNDLE_AS" -A "$STAGE/assets")
fi
"$BT/aapt2" link "${LINK[@]}" -I "$JAR" --manifest "$HERE/AndroidManifest.xml" -o "$STAGE/app.apk" "$STAGE/res.zip"
javac -nowarn -source 17 -target 17 -classpath "$JAR" -d "$STAGE/classes" \
    $(find "$SDL/android-project/app/src/main/java" "$HERE/java" -name '*.java') 2>&1 | grep -v '^Note\|^Picked\|warning' || true
find "$STAGE/classes" -name '*.class' -print0 | xargs -0 "$BT/d8" --release --min-api 29 --lib "$JAR" --output "$STAGE/dex"
(cd "$STAGE" && zip -q app.apk lib/arm64-v8a/*.so && cd dex && zip -q ../app.apk classes.dex)
KEY=${KEYSTORE:-$WORK/signing.jks}   # keep this file: Android only updates an app signed with the same key
[ -f "$KEY" ] || keytool -genkeypair -keystore "$KEY" -storepass android -alias key -keyalg RSA -keysize 2048 -validity 10000 -dname CN=personal 2>/dev/null
"$BT/zipalign" -f -P 16 4 "$STAGE/app.apk" "$STAGE/aligned.apk"
"$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --out "$APK" "$STAGE/aligned.apk"
echo "built $APK ($(du -h "$APK" | cut -f1))"
