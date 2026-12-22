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

def kit(name, base, side, trim, legs, crest, word, player, num, pattern):
    k = 2; im = Image.new('RGB', (N * k, N * k), base); d = ImageDraw.Draw(im); W = N * k
    top, hem = 0, int(W * .8)
    for ox in (0, W // 2):
        if pattern == 'chevron':
            for i, c in enumerate((side, trim)):
                y = hem * (.34 + .13 * i); h = hem * (.10 if i == 0 else .025)
                d.polygon([(ox, y - W * .06), (ox + W // 4, y + W * .05), (ox + W // 2, y - W * .06), (ox + W // 2, y - W * .06 + h), (ox + W // 4, y + W * .05 + h), (ox, y - W * .06 + h)], fill=c)
        else:
            for i in range(9):
                x = ox + W // 2 * i / 9; d.rectangle([x, hem * (.45 + .02 * i), x + W * .022, hem], fill=side)
        for x in (ox, ox + W // 2 - int(W * .045)): d.rectangle([x, hem * .30, x + W * .045, hem], fill=side)
        d.rectangle([ox, hem - W * .012, ox + W // 2, hem], fill=trim)
    cx = W // 4
    crest(d, cx + W * .085, hem * .24, W * .024, trim)
    f = font(int(W * .043)); d.text((cx, hem * .40), word, font=f, fill=trim, anchor='mm')
    bx = W * 3 // 4
    d.text((bx, hem * .22), player, font=font(int(W * .034)), fill=trim, anchor='mm')
    d.text((bx, hem * .46), str(num), font=font(int(W * .17)), fill=trim, anchor='mm')
    y0 = hem; d.rectangle([0, y0, W, W], fill=base)
    d.rectangle([0, y0, W * .13, W], fill=base)                                     # sleeves: v runs shoulder (.18) to cuff (.02)
    d.rectangle([0, W * (1 - .064), W * .13, W * (1 - .050)], fill=trim); d.rectangle([0, W * (1 - .050), W * .13, W], fill=side)
    d.rectangle([W * .1515, W * .8, W * .17, W], fill=legs); d.rectangle([W * .138, W * .8, W * .1515, W], fill=trim)
    d.rectangle([W * .1575, W * .88, W * .165, W * .92], fill=legs)
    im = im.resize((N, N), Image.LANCZOS); im.save(f'{GAME}/art/kit_{name}.png')

kit('herons', (20, 92, 150), (10, 48, 92), (255, 210, 64), (16, 62, 110), heron, 'HERONS', 'RAVI K', 7, 'chevron')
kit('kites', (196, 54, 38), (122, 22, 26), (255, 232, 196), (110, 22, 28), kite, 'KITES', 'OKORO', 11, 'stripes')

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
t = t.rotate(90, expand=True); im.paste(t, (28, 60), t)
d.rectangle([0, 660, W, 688], fill=(255, 196, 40)); d.rectangle([0, 696, W, 710], fill=(14, 96, 110)); im.save(f'{GAME}/art/willow.png')
