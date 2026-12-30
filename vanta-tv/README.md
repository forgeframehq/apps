# Vanta TV

Source code for Vanta TV 1.7, a Kodi-based app for Fire TV: live TV, movies and series from your own playlists, and
Kodi video addons. The app contains no channels or playlists. Download: https://forgeframe.net/apps/

Licensed under GPL-2.0-or-later (see `LICENSE`), like Kodi. Not made or endorsed by the Kodi team.

## What the app is made of

Vanta TV is the official Kodi 21.3 "Omega" APK for 32-bit ARM with changes applied on top. Kodi's compiled engine is
not rebuilt: only its package name is changed. Kodi's own source is at
https://github.com/xbmc/xbmc/tree/21.3-Omega.

- `livetv/`: the Live TV addon (Python).
- `skin/Home.xml`: the home screen.
- `tools/build.py` and `tools/content.py`: every change made to the Kodi APK (name, version, colours, wording, removed parts).
- `tools/pack.py`: zips and signs the APK.
- `tools/livetv_xml.py`: generates the Live TV window layout.
- `tools/merge_fonts.py`: makes `fonts/arial_merged.ttf` from Kodi's font and Noto Sans fonts (`fonts/noto_indic_license.txt`).
- `artwork/`: the finished icons and pictures. `tools/art.py` drew them from two logo files that are not in this folder.
- `tests/`: tests for the Live TV addon.

## Build

Needs Python 3 with `pillow` and `cryptography`, and a JDK for `keytool` and `jarsigner`.

```bash
# kodi-21.3-Omega-armeabi-v7a.apk from https://mirrors.kodi.tv/releases/android/arm/
mkdir kodi && unzip -q kodi-21.3-Omega-armeabi-v7a.apk -d kodi
python3 tools/build.py kodi build .
VANTA_KEYSTORE_PASSWORD=choose-one python3 tools/pack.py build kodi-21.3-Omega-armeabi-v7a.apk my-key.p12 VantaTV.apk
```

`pack.py` makes a new signing key if `my-key.p12` does not exist. An APK signed with a different key cannot install over
the published one: uninstall that first.

Test the Live TV addon with `python3 tests/test_livetv.py`.

## How this folder was recovered

The scripts were rebuilt on 2026-12-30 from the record of the chat that made the app. The Live TV addon's code and
layout and `Home.xml` are byte-for-byte the files inside the published 1.7 APK. Running `content.py` on Kodi's 21.3
source gives the same skin, colours and wording as the published APK. A full rebuild from the Kodi APK has not been
repeated since.
