"""Generate all KodiX artwork (original, drawn here) into an output folder."""
import sys, os, math
from PIL import Image, ImageDraw, ImageFont, ImageFilter

OUT = sys.argv[1]
BG = (14, 11, 31)
PANEL = (26, 21, 53)
ACC = (123, 91, 245)
ACC2 = (179, 157, 255)
WHITE = (255, 255, 255)
BOLD = "/usr/share/fonts/truetype/google-fonts/Poppins-Bold.ttf"


def font(size):
    return ImageFont.truetype(BOLD, size)


def save(img, rel, **kw):
    p = os.path.join(OUT, rel)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    img.save(p, **kw)


def gradient(w, h, c1, c2):
    img = Image.new("RGB", (w, h))
    px = img.load()
    for y in range(h):
        for x in range(w):
            t = (x + y) / (w + h - 2)
            px[x, y] = tuple(int(c1[i] + (c2[i] - c1[i]) * t) for i in range(3))
    return img


def _old_mark(size, radius_frac=0.24, pad_frac=0.0):
    """Rounded violet square with a white X whose right arm is a play arrow."""
    S = size * 4
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    pad = int(S * pad_frac)
    g = gradient(64, 64, (140, 104, 255), (88, 60, 210)).resize((S, S), Image.BILINEAR)
    m = Image.new("L", (S, S), 0)
    ImageDraw.Draw(m).rounded_rectangle([pad, pad, S - pad - 1, S - pad - 1], radius=int((S - 2 * pad) * radius_frac), fill=255)
    img.paste(g, (0, 0), m)
    d = ImageDraw.Draw(img)
    c = S / 2
    r = (S - 2 * pad) * 0.26
    w = int((S - 2 * pad) * 0.105)
    # X strokes
    d.line([c - r, c - r, c + r, c + r], fill=WHITE, width=w)
    d.line([c - r, c + r, c + r, c - r], fill=WHITE, width=w)
    for (x, y) in [(c - r, c - r), (c + r, c + r), (c - r, c + r), (c + r, c - r)]:
        d.ellipse([x - w / 2, y - w / 2, x + w / 2, y + w / 2], fill=WHITE)
    return img.resize((size, size), Image.LANCZOS)


def _old_wordmark(height, color=WHITE):
    f = font(int(height * 0.9))
    tmp = Image.new("RGBA", (10, 10))
    d = ImageDraw.Draw(tmp)
    w1 = d.textlength("Kodi", font=f)
    w2 = d.textlength("X", font=f)
    img = Image.new("RGBA", (int(w1 + w2 + 8), int(height * 1.35)), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.text((0, 0), "Kodi", font=f, fill=color)
    d.text((w1, 0), "X", font=f, fill=ACC2)
    return img.crop(img.getbbox())


LOGO = Image.open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "brand", "logo.png")).convert("RGB")


def keyed(box, gain=3.2):
    """Crop the logo and turn its black background into transparency (keeps the glow)."""
    c = LOGO.crop(box)
    r, g, b = c.split()
    from PIL import ImageChops
    lum = ImageChops.lighter(ImageChops.lighter(r, g), b)
    a = lum.point(lambda v: min(255, int(max(0, v - 14) * gain)))
    out = c.convert("RGBA")
    out.putalpha(a)
    return out


def mark(size, radius_frac=0.24, pad_frac=0.0):
    return LOGO.resize((size, size), Image.LANCZOS).convert("RGBA")


def kx_mark(height):
    m = keyed((235, 250, 990, 795))
    # soften the crop edges so the glow arc behind the V fades out instead of being cut off
    w, h = m.size
    fade = Image.new("L", (w, h), 255)
    px = fade.load()
    edge_x, edge_y = int(w * 0.16), int(h * 0.10)
    for y in range(h):
        fy = min(1.0, (h - 1 - y) / float(edge_y))
        for x in range(w):
            fx = min(1.0, x / float(edge_x), (w - 1 - x) / float(edge_x))
            px[x, y] = int(255 * min(fx, 1.0) * fy) if (fx < 1.0 or fy < 1.0) else 255
    from PIL import ImageChops
    m.putalpha(ImageChops.multiply(m.split()[3], fade))
    return m.resize((int(m.width * height / m.height), height), Image.LANCZOS)


def wordmark(height, color=WHITE):
    m = keyed((175, 835, 1085, 1000))
    return m.resize((int(m.width * height / m.height), height), Image.LANCZOS)


def lockup(height):
    m = mark(height)
    wm = wordmark(int(height * 0.78))
    gap = int(height * 0.28)
    img = Image.new("RGBA", (m.width + gap + wm.width, height), (0, 0, 0, 0))
    img.paste(m, (0, 0), m)
    img.paste(wm, (m.width + gap, (height - wm.height) // 2), wm)
    return img


def screen(w, h, logo_h):
    img = Image.new("RGBA", (w, h), (0, 0, 0, 255))
    lk = keyed((0, 0) + LOGO.size).resize((logo_h, logo_h), Image.LANCZOS)
    img.paste(lk, ((w - lk.width) // 2, (h - lk.height) // 2), lk)
    return img


def tv_banner(w, h):
    """Full-bleed tile for the TV home screen: deep violet glow, the V mark and the wordmark side by side."""
    S = 4
    W, H = w * S, h * S
    bg = Image.new("RGB", (W, H), (6, 4, 12))
    px = bg.load()
    cx, cy = W * 0.30, H * 0.62
    for y in range(H):
        for x in range(W):
            d = (((x - cx) / (W * 0.75)) ** 2 + ((y - cy) / (H * 0.95)) ** 2) ** 0.5
            t = max(0.0, 1.0 - d)
            px[x, y] = (int(6 + 70 * t * t), int(4 + 18 * t * t), int(12 + 150 * t * t))
    img = bg.convert("RGBA")
    m = kx_mark(int(H * 0.62))
    wm = wordmark(int(H * 0.20))
    gap = int(W * 0.04)
    room = int(W * 0.88) - m.width - gap
    if wm.width > room:
        wm = wm.resize((room, int(wm.height * room / wm.width)), Image.LANCZOS)
    left = (W - (m.width + gap + wm.width)) // 2
    img.alpha_composite(m, (left, (H - m.height) // 2))
    img.alpha_composite(wm, (left + m.width + gap, (H - wm.height) // 2 + int(H * 0.02)))
    return img.resize((w, h), Image.LANCZOS)


# ---------- Android launcher resources ----------
def android(res_dir, media_dir):
    for name, s in [("OK", 36), ("8X", 48), ("Dw", 72), ("M2", 96), ("Gd", 144), ("5p", 192)]:
        mark(s, pad_frac=0.04).save(os.path.join(res_dir, name + ".png"))
    banner = tv_banner(320, 180)
    banner.convert("RGB").save(os.path.join(res_dir, "OA.png"))
    launch = screen(1920, 1080, 460)
    launch.convert("RGB").save(os.path.join(res_dir, "85.png"))
    launch.convert("RGB").save(os.path.join(res_dir, "KE.png"))
    launch.convert("RGB").save(os.path.join(media_dir, "applaunch_screen.png"))
    launch.convert("RGB").save(os.path.join(media_dir, "splash.jpg"), quality=90)
    banner.convert("RGB").save(os.path.join(media_dir, "banner.png"))
    for s in (16, 32, 48, 80, 120, 256):
        mark(s).save(os.path.join(media_dir, "icon%dx%d.png" % (s, s)))
    mark(128).save(os.path.join(media_dir, "vendor_icon.png"))
    lk = wordmark(110)
    canvas = Image.new("RGBA", (max(465, lk.width), 128), (0, 0, 0, 0))
    canvas.paste(lk, (0, 0), lk)
    canvas.save(os.path.join(media_dir, "vendor_logo.png"))


# ---------- skin icons ----------
def icon(kind, size=96, color=WHITE):
    S = size * 4
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    w = int(S * 0.075)
    c = S / 2

    def line(pts):
        d.line(pts, fill=color, width=w, joint="curve")
        for i in range(0, len(pts), 2):
            x, y = pts[i], pts[i + 1]
            d.ellipse([x - w / 2, y - w / 2, x + w / 2, y + w / 2], fill=color)

    if kind == "home":
        line([S * .2, S * .5, c, S * .22, S * .8, S * .5])
        line([S * .28, S * .48, S * .28, S * .78, S * .72, S * .78, S * .72, S * .48])
    elif kind == "search":
        r = S * .2
        d.ellipse([S * .24, S * .22, S * .24 + 2 * r, S * .22 + 2 * r], outline=color, width=w)
        line([S * .58, S * .56, S * .78, S * .76])
    elif kind == "download":
        line([c, S * .2, c, S * .6])
        line([S * .33, S * .44, c, S * .62, S * .67, S * .44])
        line([S * .22, S * .68, S * .22, S * .8, S * .78, S * .8, S * .78, S * .68])
    elif kind == "zip":
        line([S * .2, S * .3, S * .2, S * .76, S * .8, S * .76, S * .8, S * .38, S * .5, S * .38, S * .42, S * .28, S * .2, S * .28])
        for y in (.46, .56, .66):
            d.rectangle([c - w * .6, S * y - w * .35, c + w * .6, S * y + w * .35], fill=color)
    elif kind == "repo":
        for y in (.3, .5, .7):
            d.rounded_rectangle([S * .2, S * (y - .08), S * .8, S * (y + .08)], radius=int(S * .04), outline=color, width=int(w * .8))
            d.ellipse([S * .28, S * y - w * .5, S * .28 + w, S * y + w * .5], fill=color)
    elif kind == "source":
        line([S * .2, S * .32, S * .2, S * .74, S * .8, S * .74, S * .8, S * .4, S * .5, S * .4, S * .42, S * .3, S * .2, S * .3])
        line([c, S * .5, c, S * .66])
        line([S * .42, S * .58, S * .58, S * .58])
    elif kind == "update":
        d.arc([S * .22, S * .22, S * .78, S * .78], start=30, end=300, fill=color, width=w)
        ax, ay = c + S * .28 * math.cos(math.radians(300)), c + S * .28 * math.sin(math.radians(300))
        d.polygon([(ax - S * .02, ay - S * .14), (ax + S * .16, ay + S * .02), (ax - S * .06, ay + S * .08)], fill=color)
    elif kind == "manage":
        for i, y in enumerate((.3, .5, .7)):
            line([S * .2, S * y, S * .8, S * y])
            x = S * (.36, .62, .44)[i]
            d.ellipse([x - w * 1.1, S * y - w * 1.1, x + w * 1.1, S * y + w * 1.1], fill=color)
    elif kind == "settings":
        r1, r2 = S * .29, S * .2
        for k in range(8):
            a = math.radians(k * 45)
            d.line([c + r2 * math.cos(a), c + r2 * math.sin(a), c + (r1 + S * .04) * math.cos(a), c + (r1 + S * .04) * math.sin(a)], fill=color, width=int(w * 1.5))
        d.ellipse([c - r2 - w * .4, c - r2 - w * .4, c + r2 + w * .4, c + r2 + w * .4], fill=color)
        d.ellipse([c - S * .09, c - S * .09, c + S * .09, c + S * .09], fill=(0, 0, 0, 0))
    elif kind == "power":
        d.arc([S * .22, S * .26, S * .78, S * .82], start=-60, end=240, fill=color, width=w)
        line([c, S * .18, c, S * .5])
    elif kind == "tv":
        d.rounded_rectangle([S * .16, S * .24, S * .84, S * .68], radius=int(S * .06), outline=color, width=w)
        line([S * .36, S * .8, S * .64, S * .8])
        d.polygon([(S * .44, S * .36), (S * .6, S * .46), (S * .44, S * .56)], fill=color)
    elif kind == "play":
        d.polygon([(S * .34, S * .24), (S * .78, c), (S * .34, S * .76)], fill=color)
    return img.resize((size, size), Image.LANCZOS)


def rounded(size, radius, fill):
    S = size * 4
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(img).rounded_rectangle([0, 0, S - 1, S - 1], radius=radius * 4, fill=fill)
    return img.resize((size, size), Image.LANCZOS)


def ring(size, radius, width, fill):
    S = size * 4
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(img).rounded_rectangle([0, 0, S - 1, S - 1], radius=radius * 4, outline=fill, width=width * 4)
    return img.resize((size, size), Image.LANCZOS)


def skin(media_dir):
    k = os.path.join(media_dir, "vx")
    os.makedirs(k, exist_ok=True)
    Image.new("RGBA", (8, 8), WHITE + (255,)).save(os.path.join(k, "white.png"))
    rounded(96, 28, WHITE + (255,)).save(os.path.join(k, "tile.png"))
    ring(96, 28, 4, WHITE + (255,)).save(os.path.join(k, "ring.png"))
    ring(96, 28, 2, WHITE + (255,)).save(os.path.join(k, "edge.png"))
    for kind in ("tv", "home", "search", "download", "zip", "repo", "source", "update", "manage", "settings", "power", "play"):
        icon(kind, 96).save(os.path.join(k, "ic_%s.png" % kind))
        # rail buttons: 120x104 canvas, icon 44px
        ic = icon(kind, 44)
        nf = Image.new("RGBA", (120, 104), (0, 0, 0, 0))
        dim = Image.new("RGBA", ic.size, (0, 0, 0, 0))
        dim.paste(Image.new("RGBA", ic.size, (150, 144, 180, 255)), (0, 0), ic)
        nf.paste(dim, (38, 30), dim)
        nf.save(os.path.join(k, "rail_%s_nf.png" % kind))
        fo = Image.new("RGBA", (120, 104), (0, 0, 0, 0))
        pill = ring(80, 24, 3, WHITE + (255,))
        fo.paste(pill, (20, 12), pill)
        fo.paste(ic, (38, 30), ic)
        fo.save(os.path.join(k, "rail_%s_fo.png" % kind))
    kx_mark(120).save(os.path.join(k, "mark.png"))
    wordmark(96).save(os.path.join(k, "wordmark.png"))
    mark(512).save(os.path.join(media_dir, "..", "resources", "icon.png"))


def livetv(addon_dir):
    """Textures and icon for the bundled Live TV addon."""
    media = os.path.join(addon_dir, "resources", "skins", "Default", "media")
    os.makedirs(media, exist_ok=True)
    Image.new("RGBA", (8, 8), WHITE + (255,)).save(os.path.join(media, "lt_white.png"))
    rounded(96, 24, WHITE + (255,)).save(os.path.join(media, "lt_tile.png"))
    ring(96, 24, 3, WHITE + (255,)).save(os.path.join(media, "lt_ring.png"))
    rounded(32, 16, WHITE + (255,)).save(os.path.join(media, "lt_dot.png"))
    brand = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "brand", "livetv.png")
    Image.open(brand).convert("RGB").resize((512, 512), Image.LANCZOS).save(os.path.join(addon_dir, "resources", "livetv.png"))


if __name__ == "__main__":
    res_dir, media_dir, skin_media = sys.argv[1], sys.argv[2], sys.argv[3]
    android(res_dir, media_dir)
    if "android-only" not in sys.argv:
        skin(skin_media)
        livetv(sys.argv[4])
    print("art ok")
