"""Paints the kit atlases (invented teams) and small tiling textures into game/art. Usage: python make_kits.py <game dir> <font.ttf>"""
import sys, math
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageFilter
GAME, FONT = sys.argv[1:3]
N = 1024
# Atlas: x 0-.5 front of the shirt, .5-1 back. y .0-.8 of the picture is the shirt (collar to hem);
# the bottom fifth holds sleeve (left), collar and trousers colours. Matches cloth_uv() in build_player.py.
def font(s): return ImageFont.truetype(FONT, s)

def heron(d, x, y, s, c):                                     # little bird crest
    d.polygon([(x - s, y + .2 * s), (x - .1 * s, y - .5 * s), (x + .25 * s, y - .35 * s), (x + s, y - .7 * s), (x + .45 * s, y + .05 * s), (x + .1 * s, y + .7 * s), (x - .1 * s, y + .3 * s)], fill=c)
def kite(d, x, y, s, c):
    d.polygon([(x, y - s), (x + .7 * s, y - .1 * s), (x, y + s), (x - .7 * s, y - .1 * s)], fill=c); d.line([(x, y - s), (x, y + s)], fill=(30, 20, 20), width=3); d.line([(x - .7 * s, y - .1 * s), (x + .7 * s, y - .1 * s)], fill=(30, 20, 20), width=3)

def otter(d, x, y, s, c):                                     # two ripples and a head
    d.ellipse([x - .45 * s, y - .9 * s, x + .45 * s, y - .05 * s], fill=c)
    for i in (0, 1): d.arc([x - s, y + (.05 + .4 * i) * s, x + s, y + (.75 + .4 * i) * s], 200, 340, fill=c, width=max(3, int(.17 * s)))
def ember(d, x, y, s, c): d.polygon([(x, y - s), (x + .30 * s, y - .25 * s), (x + .62 * s, y - .45 * s), (x + .70 * s, y + .35 * s), (x + .3 * s, y + .95 * s), (x - .3 * s, y + .95 * s), (x - .70 * s, y + .30 * s), (x - .35 * s, y - .30 * s)], fill=c)

def creases(n, seed):
    """Soft folds and side shading for a shirt, as a multiplier. Folds fan down from the armpits and gather at the hem."""
    r = np.random.default_rng(seed); yy, xx = np.mgrid[0:n, 0:n] / n; k = np.ones((n, n), np.float32)
    v = yy / .8
    for ox in (0, .5):
        u = (xx - ox) / .5; on = (u >= 0) & (u < 1) & (v < 1)
        for i in range(15):
            side = 1 if i % 2 else -1; x0 = .5 + side * r.uniform(.24, .46); y0 = r.uniform(.26, .80); L = r.uniform(.14, .34); a = r.uniform(.35, 1.15) * -side
            dx, dy = u - x0, (v - y0) * 1.5; al = dx * math.sin(a) + dy * math.cos(a); ac = dx * math.cos(a) - dy * math.sin(a) + .10 * al * al * side * 3
            w = .012 + .020 * np.clip(al / L, 0, 1); f = np.clip(al / L, 0, 1) * np.clip((1 - al / L) * 2, 0, 1) * on
            k -= .10 * f * np.exp(-(ac / w) ** 2); k += .07 * f * np.exp(-((ac - 1.9 * w) / w) ** 2)
        k -= on * (.17 * np.clip((np.abs(u - .5) - .33) / .17, 0, 1) ** 1.5)
        k -= on * .10 * np.clip((v - .88) / .12, 0, 1) * (1 + .6 * np.sin(u * 46 + 2 * np.sin(u * 9)))
    return k

def kit(name, base, side, trim, legs, crest, word, player, num, pattern):
    k = 2; im = Image.new('RGB', (N * k, N * k), base); d = ImageDraw.Draw(im); W = N * k
    top, hem = 0, int(W * .8)
    for ox in (0, W // 2):
        if ox and pattern != 'yoke': pass                         # the back stays plain behind the number
        elif pattern == 'chevron':
            for i, c in enumerate((side, trim)):
                y = hem * (.34 + .13 * i); h = hem * (.10 if i == 0 else .025)
                d.polygon([(ox, y - W * .06), (ox + W // 4, y + W * .05), (ox + W // 2, y - W * .06), (ox + W // 2, y - W * .06 + h), (ox + W // 4, y + W * .05 + h), (ox, y - W * .06 + h)], fill=c)
        elif pattern == 'yoke':                                # dark shoulders, a fine line under them
            d.polygon([(ox, 0), (ox + W // 2, 0), (ox + W // 2, hem * .20), (ox + W // 4, hem * .29), (ox, hem * .20)], fill=side)
            d.line([(ox, hem * .20), (ox + W // 4, hem * .29), (ox + W // 2, hem * .20)], fill=trim, width=int(W * .008), joint='curve')
        elif pattern == 'sash':
            q = W * .10; a, b = (0, 1) if ox == 0 else (1, 0); x0, x1 = ox + W // 2 * a, ox + W // 2 * b; g = W * .012
            d.polygon([(x0, hem * .28), (x0, hem * .28 + q), (x1, hem * .86 + q), (x1, hem * .86)], fill=side)
            for e in (-g, q): d.polygon([(x0, hem * .28 + e), (x0, hem * .28 + e + g), (x1, hem * .86 + e + g), (x1, hem * .86 + e)], fill=trim)
        else:
            for i in range(9):
                x = ox + W // 2 * i / 9; d.rectangle([x, hem * (.45 + .02 * i), x + W * .022, hem], fill=side)
        for x in (ox, ox + W // 2 - int(W * .045)): d.rectangle([x, hem * .30, x + W * .045, hem], fill=side)
        d.rectangle([ox, hem - W * .012, ox + W // 2, hem], fill=trim)
    cx = W // 4
    crest(d, cx + W * .085, hem * .24, W * .024, trim)
    f = font(int(W * .043)); d.text((cx, hem * .40), word, font=f, fill=trim, anchor='mm')
    d.rectangle([cx - W * .0035, 0, cx + W * .0035, hem * .20], fill=side)                # placket and buttons
    for i in range(3): d.ellipse([cx - W * .003, hem * (.09 + .045 * i), cx + W * .003, hem * (.09 + .045 * i) + W * .006], fill=trim)
    bx = W * 3 // 4
    d.text((bx, hem * .165), player, font=font(int(W * .036)), fill=trim, anchor='mm')
    d.text((bx, hem * .37), str(num), font=font(int(W * .23)), fill=trim, anchor='mm')
    y0 = hem; d.rectangle([0, y0, W, W], fill=base)
    d.rectangle([0, y0, W * .13, W], fill=base)                                     # sleeves: v runs shoulder (.18) to cuff (.02)
    d.rectangle([0, W * (1 - .064), W * .13, W * (1 - .050)], fill=trim); d.rectangle([0, W * (1 - .050), W * .13, W], fill=side)
    d.rectangle([W * .1515, W * .8, W * .17, W], fill=legs); d.rectangle([W * .138, W * .8, W * .1515, W], fill=legs); d.rectangle([W * .1405, W * .8, W * .1432, W], fill=trim); d.rectangle([W * .1452, W * .8, W * .1475, W], fill=trim)
    d.rectangle([W * .1575, W * .88, W * .165, W * .92], fill=legs)
    im = im.resize((N, N), Image.LANCZOS)
    im = Image.fromarray(np.clip(np.asarray(im, np.float32) * creases(N, num)[..., None], 0, 255).astype(np.uint8)); im.save(f'{GAME}/art/kit_{name}.png')

kit('herons', (22, 74, 142), (12, 40, 84), (250, 204, 72), (20, 68, 132), heron, 'HERONS', 'ADEBO', 63, 'chevron')
kit('kites', (124, 26, 44), (78, 14, 28), (246, 214, 160), (116, 24, 40), kite, 'KITES', 'TALLIS', 52, 'stripes')
kit('otters', (22, 124, 82), (10, 66, 48), (240, 244, 226), (18, 108, 72), otter, 'OTTERS', 'LINDQVIST', 71, 'yoke')
kit('embers', (52, 54, 64), (240, 122, 32), (255, 206, 120), (46, 48, 57), ember, 'EMBERS', 'MARLOWE', 84, 'sash')

def tile_noise(n, cells, seed):
    r = np.random.default_rng(seed); g = r.random((cells, cells)); g = np.tile(g, (3, 3))
    im = Image.fromarray((g * 255).astype(np.uint8)).resize((3 * n, 3 * n), Image.BICUBIC); return np.asarray(im, np.float32)[n:2 * n, n:2 * n] / 255
def normal(h, strength):
    dx = (np.roll(h, -1, 1) - np.roll(h, 1, 1)) * strength; dy = (np.roll(h, -1, 0) - np.roll(h, 1, 0)) * strength
    v = np.dstack((-dx, dy, np.ones_like(h))); v /= np.linalg.norm(v, axis=2, keepdims=True); return Image.fromarray(((v * .5 + .5) * 255).astype(np.uint8))
n = 512                                                        # cloth: long soft folds
yy, xx = np.mgrid[0:n, 0:n] / n
w = tile_noise(n, 4, 1); w2 = tile_noise(n, 9, 2)
h = np.sin(2 * math.pi * (3 * xx + 2 * yy + 1.1 * w)) * .5 + np.abs(np.sin(2 * math.pi * (2 * yy - xx + 1.3 * w2))) * .5
normal(h, 9).save(f'{GAME}/art/cloth_n.png')
g = .5 * tile_noise(n, 8, 3) + .3 * tile_noise(n, 40, 4) + .5 * tile_noise(n, 170, 5)   # turf grain
g = (g - g.min()) / (g.max() - g.min()); Image.fromarray((g * 255).astype(np.uint8)).save(f'{GAME}/art/grain.png')

# the bat's willow face and its (invented) maker's sticker
r = np.random.default_rng(3); H, W = 1024, 256
x = np.linspace(0, 1, W); g = np.zeros((H, W))
for i in range(9):
    c = (i + .5) / 9 + .01 * np.sin(np.linspace(0, 3, H) + i); g += np.exp(-((x[None] - c[:, None]) / .006) ** 2) * .5
m = np.asarray(Image.fromarray((r.random((24, W)) * 255).astype(np.uint8)).resize((W, H), Image.BICUBIC), float) / 255 - .5
im = Image.fromarray(np.clip(np.array([226, 190, 132])[None, None] * (1 - .16 * g + .10 * m)[..., None], 0, 255).astype(np.uint8)); d = ImageDraw.Draw(im)
t = Image.new('RGBA', (560, 200), (0, 0, 0, 0)); ImageDraw.Draw(t).text((280, 100), 'MONSOON', font=ImageFont.truetype(GAME + '/art/BarlowCondensed-ExtraBold.ttf', 150), fill=(14, 96, 110, 255), anchor='mm')
t = t.rotate(270, expand=True); im.paste(t, (28, 60), t)
d.rectangle([0, 660, W, 688], fill=(255, 196, 40)); d.rectangle([0, 696, W, 710], fill=(14, 96, 110)); im.save(f'{GAME}/art/willow.png')
