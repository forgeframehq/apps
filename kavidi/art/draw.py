"""Shared 2D drawing helpers: the lotus mark, gold gradients, emboss."""
import math

import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter

SS = 4


def petal(cx, cy, ang, length, width, n=90):
    """A pointed petal starting at (cx, cy) and pointing along ang (radians, up = -pi/2)."""
    pts = []
    for side in (1, -1):
        ts = np.linspace(0, 1, n) if side == 1 else np.linspace(1, 0, n)
        for t in ts:
            w = width * (math.sin(math.pi * t ** 0.82) ** 0.9) * 0.5 * side
            d = length * t
            pts.append((cx + math.cos(ang) * d - math.sin(ang) * w, cy + math.sin(ang) * d + math.cos(ang) * w))
    return pts


def lotus_mask(size, gap=0.020):
    """Seven-petal lotus as an L mask; gap leaves the dark line between petals."""
    s = size * SS
    m = Image.new("L", (s, s), 0)
    d = ImageDraw.Draw(m)
    cx, cy = s * 0.5, s * 0.80
    for deg, ln, wd in ((84, .48, .22), (57, .54, .25), (29, .60, .27), (0, .64, .28)):
        for sg in ((1, -1) if deg else (1,)):
            a = math.radians(-90 + sg * deg)
            p = petal(cx, cy, a, ln * s, wd * s)
            g = gap * s
            for x, y in p:  # PIL's wide-line joints spike at the tips, so stamp the gap instead
                d.ellipse((x - g, y - g, x + g, y + g), fill=0)
            d.polygon(p, fill=255)
    return m.resize((size, size), Image.LANCZOS)


def vgrad(size, stops):
    """Vertical gradient, stops = [(pos, (r, g, b))...]."""
    w, h = size
    ys = np.linspace(0, 1, h)
    pos = [p for p, _ in stops]
    cols = np.stack([np.interp(ys, pos, [c[i] for _, c in stops]) for i in range(3)], -1)
    return Image.fromarray(np.repeat(cols[:, None], w, 1).astype(np.uint8), "RGB")


GOLD = [(0, (255, 232, 158)), (.28, (240, 190, 84)), (.55, (214, 152, 44)), (.8, (238, 188, 84)), (1, (176, 112, 26))]
CREAM = [(0, (255, 250, 232)), (.6, (246, 230, 196)), (1, (222, 196, 150))]


def grain(im, amount, seed=1, blur=0.6):
    r = np.random.default_rng(seed).normal(0, 1, (im.height, im.width))
    g = Image.fromarray(np.clip(r * 40 + 128, 0, 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(blur))
    n = (np.asarray(g).astype(np.float32) - 128) * amount
    a = np.asarray(im).astype(np.float32)
    a[..., :3] = np.clip(a[..., :3] + n[..., None], 0, 255)
    return Image.fromarray(a.astype(np.uint8), im.mode)


def embossed(mask, fill, depth=3, light=130, dark=130):
    """Fills mask with an image and gives its edges a lit top-left and a shaded bottom-right."""
    f = fill.convert("RGB")
    b = mask.filter(ImageFilter.GaussianBlur(depth * 0.6))
    hi = ImageChops.subtract(b, ImageChops.offset(b, depth, depth))
    lo = ImageChops.subtract(b, ImageChops.offset(b, -depth, -depth))
    f = Image.composite(Image.new("RGB", f.size, (255, 250, 225)), f, hi.point(lambda v: min(255, v * light // 100)))
    f = Image.composite(Image.new("RGB", f.size, (70, 34, 4)), f, lo.point(lambda v: min(255, v * dark // 100)))
    f.putalpha(mask)
    return f


def shadow(mask, blur, offset, alpha, pad=0):
    s = Image.new("RGBA", mask.size, (0, 0, 0, 0))
    moved = Image.new("L", mask.size, 0)
    moved.paste(mask, offset)
    a = moved.filter(ImageFilter.GaussianBlur(blur)).point(lambda v: int(v * alpha))
    s.putalpha(a)
    return s


def rounded(size, radius, inset=0):
    w, h = size
    m = Image.new("L", (w * SS, h * SS), 0)
    ImageDraw.Draw(m).rounded_rectangle((inset * SS, inset * SS, (w - inset) * SS - 1, (h - inset) * SS - 1),
                                        max(0, radius - inset) * SS, fill=255)
    return m.resize(size, Image.LANCZOS)



def deepen(im, sat=1.18, gamma=1.18):
    """Blender's plain view transform washes dark wood out; this brings the depth back."""
    a = np.asarray(im.convert("RGBA")).astype(np.float32)
    g = a[..., :3].mean(-1, keepdims=True)
    a[..., :3] = 255 * (np.clip(g + (a[..., :3] - g) * sat, 0, 255) / 255) ** gamma
    return Image.fromarray(a.astype(np.uint8), "RGBA")
