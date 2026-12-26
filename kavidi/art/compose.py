"""Turns the raw Blender renders into the files the game loads.

    python3 art/compose.py RAW_DIR          everything but the title board
    python3 art/compose.py RAW_DIR title    only the title board (after render_blender.py ... title)
"""
import os
import sys

import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from draw import CREAM, GOLD, deepen, embossed, grain, lotus_mask, rounded, shadow, vgrad

RAW = sys.argv[1]
OUT = "app/assets/art"
FONTS = "app/assets/fonts"
CELL = 144
os.makedirs(OUT, exist_ok=True)


def font(name, size):
    return ImageFont.truetype(f"{FONTS}/{name}.ttf", size)


def raw(name):
    return Image.open(f"{RAW}/{name}.png").convert("RGBA")


def text_mask(size, xy, text, f, anchor="mm"):
    m = Image.new("L", size, 0)
    ImageDraw.Draw(m).text(xy, text, fill=255, font=f, anchor=anchor)
    return m


def gild(im):
    """Recolours a cut-out flourish in the same gold as the lettering."""
    lum = np.asarray(im.convert("L")).astype(np.float32) / 255
    stops = np.array([[96, 48, 8], [206, 134, 36], [250, 206, 104], [255, 242, 196]], np.float32)
    rgb = np.stack([np.interp(lum, (0.15, 0.45, 0.72, 0.95), stops[:, i]) for i in range(3)], -1)
    return Image.fromarray(np.dstack([rgb, np.asarray(im)[..., 3]]).astype(np.uint8), "RGBA")


def cut_title():
    im = deepen(raw("title"), 1.2, 1.28)
    pad = Image.new("RGBA", im.size, (0, 0, 0, 0))
    pad.alpha_composite(shadow(im.getchannel("A"), 20, (14, 26), 0.7))
    pad.alpha_composite(im)
    pad.save(f"{OUT}/title_board.png")


if sys.argv[2:] == ["title"]:
    cut_title()
    sys.exit()

# --- pieces: all one width, so the game can swap styles freely
for style in ("disc", "pawn", "coin"):
    for color in ("red", "blue", "yellow", "green", "purple", "black"):
        deepen(raw(f"piece_{style}_{color}"), 1.22, 1.12).save(f"{OUT}/piece_{style}_{color}.png")

# --- START squares: a grey tile per board that the game tints with the player's colour, and the lettering on it
def start_tile(style):
    at = 684 + 4 * 144 - 72
    t = deepen(raw(f"board_{style}"), 1, 1.2).crop((612, at, 756, at + 144)).convert("L")
    v = np.asarray(t).astype(np.float32)
    v = np.clip(1 + (v / np.median(v[20:-20, 20:-20]) - 1) * 1.5, 0.35, 1.25) / 1.25 * 255
    edge = Image.new("L", (576, 576), 0)
    ImageDraw.Draw(edge).rounded_rectangle((14, 14, 561, 561), 26, fill=255)
    return Image.merge("LA", (Image.fromarray(v.astype(np.uint8)), edge.resize((144, 144), Image.LANCZOS))).convert("RGBA")


def start_mark():
    m = Image.new("L", (288, 288), 0)
    m.paste(lotus_mask(132), (78, 10))
    m = ImageChops.lighter(m, text_mask(m.size, (144, 188), "START", font("NotoSans-Bold", 76)))
    out = shadow(m, 5, (0, 4), 0.75)
    out.alpha_composite(embossed(m, vgrad(m.size, [(0, (255, 244, 214)), (1, (255, 226, 160))]), 1))
    return out


MARK = start_mark()
MARK.save(f"{OUT}/start_mark.png")
# the four sides on the little board pictures, in the colours a first game starts with
SIDES = (((216, 48, 43), (0, 1)), ((240, 168, 24), (0, -1)), ((47, 98, 217), (1, 0)), ((42, 145, 72), (-1, 0)))

# --- boards: HOME lettering and the gold corners
for side, style in [(n, st) for n in (7, 5) for st in ("teak", "rosewood", "marble")]:
    name = f"board_{style}" if side == 7 else f"board5_{style}"
    if not os.path.exists(f"{RAW}/{name}.png"):
        continue
    CELL = 144 if side == 7 else 1368 / 7.5
    big = CELL / 144
    im = raw(name)
    im = deepen(im, 1.05, 1.05) if style == "marble" else deepen(im, 1.22, 1.32)
    mid = im.width // 2

    def stamp(mask, color, x, y):
        layer = Image.new("RGBA", mask.size, (*color, 0))
        layer.putalpha(mask)
        im.alpha_composite(layer, (int(x - mask.width / 2), int(y - mask.height / 2)))

    stamp(lotus_mask(round(72 * big)), (84, 36, 8), mid, mid - 32 * big)
    stamp(text_mask((round(CELL), 90), (round(CELL) // 2, 45), "HOME", font("NotoSans-Bold", round(40 * big))), (74, 28, 6), mid, mid + 28 * big)
    # gold corners on the carved frame
    cor = gild(Image.open("art/corner_board.png"))
    cor = cor.resize((round(cor.width * CELL / 300), round(cor.height * CELL / 300)), Image.LANCZOS)
    edge = round((side / 2 + 0.47) * CELL)
    at = (mid - edge + 6, mid + edge - cor.height - 4)
    flipx, flipy = Image.FLIP_LEFT_RIGHT, Image.FLIP_TOP_BOTTOM
    right, up = im.width - cor.width - at[0], im.height - cor.height - at[1]
    im.alpha_composite(cor, at)
    im.alpha_composite(cor.transpose(flipx), (right, at[1]))
    im.alpha_composite(cor.transpose(flipy), (at[0], up))
    im.alpha_composite(cor.transpose(flipx).transpose(flipy), (right, up))
    # soft contact shadow under the whole board
    pad = Image.new("RGBA", im.size, (0, 0, 0, 0))
    pad.alpha_composite(shadow(im.getchannel("A"), 13, (6, 14), 0.62))
    pad.alpha_composite(im)
    pad.save(f"{OUT}/{name}.png")
    tile = start_tile(style)
    if side == 7:
        tile.save(f"{OUT}/start_{style}.png")
    for col, (cx, cy) in SIDES:
        t = ImageChops.multiply(tile, Image.new("RGBA", tile.size, (*col, 255))).resize((round(CELL),) * 2, Image.LANCZOS)
        t.alpha_composite(MARK.resize(t.size, Image.LANCZOS))
        pad.alpha_composite(t, tuple(round(mid + c * (side // 2 + 1) * CELL - CELL / 2) for c in (cx, cy)))
    pad.resize((400, 400), Image.LANCZOS).save(f"{OUT}/{name.replace("board", "thumb")}.png")

# HOME lettering for the title scene's 3D board, dark ink on transparent
h = Image.new("RGBA", (512, 512), (0, 0, 0, 0))
m = ImageChops.lighter(lotus_mask(512).resize((250, 250)).crop((0, 0, 250, 250)), Image.new("L", (250, 250), 0))
h.paste((0, 0, 0, 255), (131, 20), m)
hm = text_mask((512, 512), (256, 356), "HOME", font("NotoSans-Bold", 140))
h.paste((0, 0, 0, 255), (0, 0), hm)
h.save(f"{RAW}/home_decal.png")

h = Image.new("RGBA", (512, 512), (0, 0, 0, 0))
h.paste((0, 0, 0, 255), (0, 0), text_mask((512, 512), (256, 340), "START", font("NotoSans-Bold", 136)))
h.paste((0, 0, 0, 255), (141, 36), lotus_mask(230))
h.save(f"{RAW}/start_decal.png")

# --- the throwing tray, with the mockup's gold corners
im = deepen(raw("tray"), 1.12, 1.12)
cor = gild(Image.open("art/corner_tray.png"))
cor = cor.resize((round(cor.width * 0.50), round(cor.height * 0.50)), Image.LANCZOS)
box = im.getchannel("A").point(lambda v: 255 if v > 128 else 0).getbbox()
x0, x1 = box[0] + 58, box[2] - 58 - cor.width
y0, y1 = box[1] + 50, box[3] - 62 - cor.height
for fx, fy, x, y in ((0, 0, x0, y1), (1, 0, x1, y1), (0, 1, x0, y0), (1, 1, x1, y0)):
    c = cor.transpose(Image.FLIP_LEFT_RIGHT) if fx else cor
    im.alpha_composite(c.transpose(Image.FLIP_TOP_BOTTOM) if fy else c, (x, y))
pad = Image.new("RGBA", im.size, (0, 0, 0, 0))
pad.alpha_composite(shadow(im.getchannel("A"), 10, (0, 10), 0.6))
pad.alpha_composite(im)
pad.save(f"{OUT}/tray.png")

# --- buttons and frames, stretched by the game as nine-patches
def pill(name, w, h, face, radius=None, rim=5, pad=16):
    r = radius or h // 2
    size = (w + pad * 2, h + pad * 2)

    def ring(inset):
        m = Image.new("L", size, 0)
        m.paste(rounded((w, h), r, inset), (pad, pad))
        return m

    im = Image.new("RGBA", size, (0, 0, 0, 0))
    im.alpha_composite(shadow(ring(0), 7, (0, 7), 0.60))
    im.alpha_composite(embossed(ring(0), vgrad(size, GOLD), 2))
    im.alpha_composite(embossed(ring(rim), vgrad(size, [(0, (92, 52, 12)), (1, (150, 96, 28))]), 1))
    im.alpha_composite(embossed(ring(rim + 2), grain(face(size), 0.45), 2, 90, 70))
    im.save(f"{OUT}/{name}.png")


gold_face = lambda s: vgrad(s, [(0, (255, 226, 140)), (.22, (246, 202, 98)), (.55, (226, 168, 58)), (.86, (240, 194, 92)), (1, (206, 146, 44))])
gold_down = lambda s: vgrad(s, [(0, (196, 140, 44)), (.5, (214, 158, 56)), (1, (232, 184, 84))])
teal_face = lambda s: vgrad(s, [(0, (6, 80, 76)), (.5, (5, 64, 62)), (1, (4, 50, 50))])
teal_down = lambda s: vgrad(s, [(0, (3, 40, 40)), (1, (5, 60, 58))])
dark_face = lambda s: vgrad(s, [(0, (4, 42, 44)), (1, (3, 34, 36))])
cream_face = lambda s: vgrad(s, [(0, (255, 248, 228)), (1, (240, 222, 186))])
pill("btn_gold", 240, 128, gold_face)
pill("btn_gold_down", 240, 128, gold_down)
pill("btn_teal", 240, 128, teal_face)
pill("btn_teal_down", 240, 128, teal_down)
pill("panel", 160, 160, dark_face, 40, 4)
pill("plate", 160, 80, cream_face, 40, 4, 10)
pill("round_dark", 104, 104, lambda s: vgrad(s, [(0, (78, 46, 24)), (1, (40, 22, 12))]), None, 6, 12)

# --- lotus marks and a soft round glow
for name, stops in (("lotus_gold", GOLD), ("lotus_cream", CREAM)):
    embossed(lotus_mask(256), vgrad((256, 256), stops), 2).save(f"{OUT}/{name}.png")
g = np.clip(1 - np.hypot(*(np.mgrid[0:256, 0:256] - 127.5)) / 127.5, 0, 1) ** 2
rgba = np.dstack([np.full((256, 256, 3), 255), g * 255]).astype(np.uint8)
Image.fromarray(rgba, "RGBA").save(f"{OUT}/glow.png")


# --- Sudhi's Grok pictures (art/grok). Two come on flat pink, which is keyed out here
def unpink(path):
    a = np.asarray(Image.open(path).convert("RGB")).astype(np.float32)
    bg = np.median(np.concatenate([a[:40].reshape(-1, 3), a[-40:].reshape(-1, 3)]), 0)
    # gold has more green than blue; the backdrop is the other way round by a wide margin
    pink = (a[..., 2] - a[..., 1]) / (bg[2] - bg[1])
    alpha = 1 - np.clip((pink - 0.10) / 0.62, 0, 1)
    fg = np.clip((a - bg * (1 - alpha[..., None])) / np.maximum(alpha[..., None], 0.05), 0, 255)
    fg[..., 2] = np.minimum(fg[..., 2], fg[..., 1] * 1.04 + 6)      # no pink fringe
    fg[..., 1] = np.maximum(fg[..., 1], fg[..., 0] * 0.50)
    out = Image.fromarray(np.dstack([fg, alpha * 255]).astype(np.uint8), "RGBA")
    return out.crop(out.getchannel("A").point(lambda v: 255 if v > 40 else 0).getbbox())


G = "art/grok"
im = unpink(f"{G}/01_logo.jpg")
im = im.resize((900, round(im.height * 900 / im.width)), Image.LANCZOS)
pad = Image.new("RGBA", (im.width + 80, im.height + 80), (0, 0, 0, 0))
body = Image.new("L", pad.size, 0)
body.paste(im.getchannel("A"), (40, 40))
halo = Image.new("RGBA", pad.size, (36, 16, 2, 0))
halo.putalpha(body.filter(ImageFilter.MaxFilter(7)).filter(ImageFilter.GaussianBlur(2)).point(lambda v: int(v * .8)))
pad.alpha_composite(shadow(body, 14, (0, 8), 0.85))
pad.alpha_composite(halo)
pad.alpha_composite(im, (40, 40))
pad.save(f"{OUT}/logo.png")
im = unpink(f"{G}/09_win_trophy.jpg")
im.thumbnail((640, 640), Image.LANCZOS)
im.save(f"{OUT}/trophy.png")

# app icon: launchers crop the 432 px adaptive layer to its middle two thirds
im = Image.open(f"{G}/02_app_icon.jpg").convert("RGB")
im.resize((512, 512), Image.LANCZOS).save("app/icon.png")
im.crop((90, 90, 1318, 1318)).resize((192, 192), Image.LANCZOS).save(f"{OUT}/icon_192.png")
im.resize((432, 432), Image.LANCZOS).save(f"{OUT}/icon_bg.png")
Image.new("RGBA", (432, 432), (0, 0, 0, 0)).save(f"{OUT}/icon_fg.png")

for f_, n_ in (("03_bg_kerala_backwaters", "backwaters"), ("04_bg_rajasthan_fort", "fort"), ("05_bg_varanasi_ghats", "ghats"),
               ("06_bg_himalayan_village", "mountains"), ("07_bg_mumbai_rooftop", "rooftop"), ("08_bg_punjab_mustard", "fields")):
    im = Image.open(f"{G}/{f_}.jpg").convert("RGB").resize((1080, 1920), Image.LANCZOS)
    im.save(f"{OUT}/bg_{n_}.jpg", quality=88)
    im.resize((270, 480), Image.LANCZOS).save(f"{OUT}/bgthumb_{n_}.jpg", quality=88)

# a marigold petal for the win screen, and small shells for the rules page
from draw import petal
m = Image.new("L", (320, 320), 0)
ImageDraw.Draw(m).polygon(petal(160, 300, -np.pi / 2, 280, 170), fill=255)
p_ = Image.new("RGBA", (80, 80), (255, 255, 255, 0))
p_.putalpha(m.resize((80, 80), Image.LANCZOS))
p_.save(f"{OUT}/petal.png")
for face in ("mouth", "back"):
    im = raw(f"shell_big_{face}")
    im.crop(im.getchannel("A").getbbox()).resize((184, 118), Image.LANCZOS).save(f"{OUT}/shell_{face}.png")
