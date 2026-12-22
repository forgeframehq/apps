"""Letters and numbers for shirts: art/letters.png (red = the letter, green = the letter with its outline) and scripts/letters.gd (where each one is).
Usage: make_letters.py <game dir> <font.ttf>"""
import sys
from PIL import Image, ImageDraw, ImageFont, ImageFilter
game, font = sys.argv[1:3]; W = 2048; out = Image.new('RGB', (W, 760)); x = y = 0; spots = {}
def row(chars, size, ring, y, height):
    f = ImageFont.truetype(font, size); x = 0
    for c in chars:
        l, t, r, b = f.getbbox(c, anchor='ls'); w = r - l + 2 * ring + 4
        if x + w > W: x = 0; y += height
        fill, full = Image.new('L', (w, height), 0), Image.new('L', (w, height), 0); at = (ring + 2 - l, height - ring - 4)
        ImageDraw.Draw(fill).text(at, c, 255, f, anchor='ls'); ImageDraw.Draw(full).text(at, c, 255, f, anchor='ls', stroke_width=ring, stroke_fill=255)
        out.paste(Image.merge('RGB', (fill, full, Image.new('L', fill.size, 0))), (x, y)); spots[c if height > 200 else c + '_'] = (x, y, w, height, r - l); x += w + 4
    return y + height
y = row('0123456789', 372, 9, 0, 300); row('ABCDEFGHIJKLMNOPQRSTUVWXYZ', 104, 0, y, 90)
out.crop((0, 0, W, 760)).save(game + '/art/letters.png')
open(game + '/scripts/letters.gd', 'w').write('class_name Letters\n## Made by tools/make_letters.py. Character: x, y, width, height in art/letters.png; small letters end in _.\nconst AT := {%s}\n' % ', '.join('"%s": [%d, %d, %d, %d]' % (k, *v[:4]) for k, v in spots.items()))
