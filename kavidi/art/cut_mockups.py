"""Cuts what the game reuses out of Sudhi's mockups: the gold flourishes.

    pip install opencv-python-headless numpy pillow
    python3 art/cut_mockups.py MOCKUP_DIR      (target.png = the sunset game screen)

MOCKUP_DIR is /mnt/project-files/cowrie/mockups. Run from kavidi/.
"""
import os
import sys

import cv2
import numpy as np
from PIL import Image, ImageFilter

SRC = sys.argv[1]
OUT = "app/assets/art"
os.makedirs(OUT, exist_ok=True)
target = Image.open(f"{SRC}/target.png").convert("RGB")


def up(im, k=2):
    return im.resize((im.width * k, im.height * k), Image.LANCZOS)


# --- carved gold corners, keyed off the dark wood (gold is much brighter)
for name, box, lo, hi in (("corner_board", (80, 1002, 184, 1120), 118, 172), ("corner_tray", (44, 1462, 166, 1564), 128, 176)):
    c = up(target.crop(box), 3)
    a = np.asarray(c).astype(np.float32)
    s = np.asarray(c.filter(ImageFilter.GaussianBlur(1.2))).astype(np.float32)
    key = s[..., 0] * 0.55 + s[..., 1] * 0.45 + 22
    t = np.clip((key - lo) / (hi - lo), 0, 1)
    alpha = (t * t * (3 - 2 * t) * 255).astype(np.uint8)
    # keep only sizeable strokes, not grain in the wood
    n, lab, st, _ = cv2.connectedComponentsWithStats((alpha > 90).astype(np.uint8))
    keep = np.isin(lab, [k for k in range(1, n) if st[k, cv2.CC_STAT_AREA] > 260]).astype(np.uint8)
    keep = cv2.dilate(keep, np.ones((5, 5), np.uint8))
    if name == "corner_board":
        keep[:262, 118:] = 0        # the ivory square beside it
        alpha[:262, 118:] = 0
    else:
        keep[:232, 165:] = 0        # lamplight on the tray
        keep[238:, :108] = 0        # the tray's rim
    Image.fromarray(np.dstack([a, alpha * keep]).astype(np.uint8), "RGBA").save(f"{OUT}/../../../art/{name}.png")
