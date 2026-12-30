#!/bin/sh
# Rebuilds every picture in app/assets/art from the mockup, art/grok and Blender. About 10 minutes on 4 cores.
#   art/make_art.sh MOCKUP_DIR        needs: pip install bpy numpy pillow opencv-python-headless
set -e
cd "$(dirname "$0")/.."
RAW=${RAW:-/tmp/kavidi-raw}
python3 art/cut_mockups.py "$1"
python3 art/cowrie.py
python3 art/render_blender.py "$RAW" shell pieces board board5 tray
python3 art/compose.py "$RAW"
python3 art/render_blender.py "$RAW" title
python3 art/compose.py "$RAW" title
