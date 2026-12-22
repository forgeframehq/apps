"""Turns a Poly Haven HDR sky (CC0) into a small vivid panorama and prints the sun's direction. Usage: python make_sky.py <in.hdr> <out.jpg>"""
import bpy, sys, math
import numpy as np
from PIL import Image
im = bpy.data.images.load(sys.argv[1]); w, h = im.size
a = np.empty(w * h * 4, np.float32); im.pixels.foreach_get(a); a = a.reshape(h, w, 4)[::-1, :, :3]
lum = a.mean(2); y, x = np.unravel_index(np.argmax(lum), lum.shape)
el = math.pi / 2 - math.pi * (y + .5) / h; az = 2 * math.pi * (x + .5) / w
print('sun elevation', round(math.degrees(el), 1), 'u', round((x + .5) / w, 4))
f = w // 2048; a = a.reshape(h // f, f, w // f, f, 3).mean((1, 3))
a = a * 1.15 / np.percentile(a[:h // f // 2].mean(2), 60) * .5
g = a.mean(2, keepdims=True); a = np.clip(g + (a - g) * 1.35, 0, None)
a = a * (1 + a / 9) / (1 + a); a = np.clip(a * 1.25, 0, 1) ** (1 / 2.2)
Image.fromarray((a * 255).astype(np.uint8)).save(sys.argv[2], quality=88)
