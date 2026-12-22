"""Paints the grass and the worn pitch as tiling textures. Usage: python make_turf.py <game dir>"""
import sys, math
import numpy as np
from PIL import Image, ImageDraw, ImageFilter
G = sys.argv[1]; r = np.random.default_rng(11)
def wrap(im, k):                                              # a blur that tiles
    n = im.size[0]; big = Image.new(im.mode, (n * 3, n * 3)); [big.paste(im, (i * n, j * n)) for i in range(3) for j in range(3)]
    return big.filter(ImageFilter.GaussianBlur(k)).crop((n, n, 2 * n, 2 * n))
def cloud(n, cells):
    g = np.tile(r.random((cells, cells)), (3, 3)); return np.asarray(Image.fromarray((g * 255).astype(np.uint8)).resize((3 * n, 3 * n), Image.BICUBIC), np.float32)[n:2 * n, n:2 * n] / 255 - .5
# grass: 1024 px is 1.6 m, short blades lying mostly one way, straw and shade between them
n = 1024; im = Image.new('RGB', (n, n), (58, 70, 28)); d = ImageDraw.Draw(im)
pal = np.array([(96, 116, 44), (116, 130, 54), (82, 104, 38), (134, 140, 70), (152, 146, 86), (70, 90, 32), (108, 126, 48)])
for i in range(46000):
    x, y = r.random(2) * n; a = r.normal(math.pi / 2, .85); L = r.uniform(7, 21); k = i / 46000
    c = pal[r.integers(len(pal))] * (.66 + .42 * k) * r.uniform(.86, 1.14); q = (x + math.cos(a) * L, y + math.sin(a) * L)
    for ox in (-n, 0, n):
        for oy in (-n, 0, n):
            if -30 < x + ox < n + 30 and -30 < y + oy < n + 30: d.line([(x + ox, y + oy), (q[0] + ox, q[1] + oy)], fill=tuple(int(v) for v in c), width=2)
a = np.asarray(im, np.float32) * (1 + .22 * cloud(n, 5) + .20 * cloud(n, 17))[..., None]; Image.fromarray(np.clip(a, 0, 255).astype(np.uint8)).save(G + '/art/grass.jpg', quality=90)
# pitch: 1024 px is 2 m of rolled clay: grit, fine cracks, scuffs, a few dry blades
base = np.array([196, 160, 122], np.float32); v = 1 + .13 * cloud(n, 4) + .12 * cloud(n, 11) + .10 * cloud(n, 40) + .10 * cloud(n, 150) + .13 * (r.random((n, n)) - .5)
a = base * v[..., None]; a[..., 2] *= 1 + .10 * cloud(n, 7)
pts = r.random((210, 2)) * n; yy, xx = np.mgrid[0:n, 0:n].astype(np.float32); d1 = np.full((n, n), 9e9, np.float32); d2 = d1.copy()
wx, wy = xx + 26 * cloud(n, 24) * 2, yy + 26 * cloud(n, 23) * 2
for px, py in pts:
    q = np.hypot((wx - px + n / 2) % n - n / 2, (wy - py + n / 2) % n - n / 2); m = q < d1; d2 = np.where(m, d1, np.minimum(d2, q)); d1 = np.where(m, q, d1)
a *= (1 - .20 * np.exp(-((d2 - d1) / 2.0) ** 2) * np.clip(.5 + 1.6 * cloud(n, 6), 0, 1))[..., None]
im = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8)); d = ImageDraw.Draw(im)
for i in range(1500):
    x, y = r.random(2) * (n - 20) + 10; t = r.random() * 6.3; L = r.uniform(3, 9); c = [(168, 136, 98), (214, 182, 142), (150, 138, 88), (134, 104, 76)][r.integers(4)]
    d.line([(x, y), (x + math.cos(t) * L, y + math.sin(t) * L)], fill=c, width=1 + int(r.random() < .3))
im.save(G + '/art/clay.jpg', quality=90)
