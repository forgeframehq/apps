#!/bin/bash
# Builds the phone test: an APK with a little made-up Windows program instead of the game, to check drawing,
# touch and sound on a real phone. Needs gcc-mingw-w64-i686 and what ../build-apk.sh needs (not Ghidra).
#   phone-test/build.sh [out.apk]
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
export WORK=${WORK:-$HERE/../work/phone-test}
mkdir -p "$WORK"; WORK=$(realpath "$WORK"); cd "$WORK"
i686-w64-mingw32-dlltool -k -d "$HERE/dsound.def" -l libds.a
i686-w64-mingw32-gcc -O1 -fno-builtin -fno-stack-protector -mno-stack-arg-probe -nostdlib -nostartfiles \
    -Wl,-e,_start,--image-base,0x400000,--disable-dynamicbase -o game.exe "$HERE/game.c" -ld3d8 -L. -lds -lkernel32 -luser32 -lgcc
python3 "$HERE/functions.py"
PROFILE= FUNCS=$WORK/functions.json LABEL="Cricket phone test" BUNDLE_AS=com.forgeframe.cricket07.phonetest \
    "$HERE/../build-apk.sh" "$WORK/game.exe" "$(realpath -m "${1:-$WORK/PhoneTest.apk}")"
