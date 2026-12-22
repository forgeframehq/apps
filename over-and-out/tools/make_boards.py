"""Paints the advertising boards: eight invented sponsors. Usage: python make_boards.py <game dir>"""
import sys
from PIL import Image, ImageDraw, ImageFont
G = sys.argv[1]; W, H = 2048, 1024; h = H // 8
im = Image.new('RGB', (W, H)); d = ImageDraw.Draw(im); f = ImageFont.truetype(G + '/art/BarlowCondensed-ExtraBold.ttf', 104); s = ImageFont.truetype(G + '/art/BarlowCondensed-SemiBold.ttf', 54)
for i, (name, tag, bg, fg) in enumerate((('MONSOON BATS', 'grown, not made', '#0e606e', '#ffc428'), ('LANTERN TEA', 'one more cup', '#7c1f2b', '#ffe9c9'), ('PEPPERCORN PHONES', 'loud and clear', '#f2b705', '#1a1a1a'), ('TIDEWAY FERRIES', 'home by dark', '#12355b', '#e8f1f2'),
        ('OLD MILL BISCUITS', 'since breakfast', '#f4efe4', '#7a3e1d'), ('KESTREL CYCLES', 'uphill is fine', '#1f7a4d', '#f5fff0'), ('BRIGHTWICK POWER', 'lights on', '#22223b', '#9be7ff'), ('OVER & OUT', 'one over to win it', '#e4572e', '#fff7e6'))):
    fg = '#e9ecef' if i % 3 else '#f2c14e'                      # dark boards, one coloured block at the start of each
    d.rectangle([0, i * h, W, i * h + h], fill='#14181d'); d.rectangle([0, i * h, 150, i * h + h], fill=bg); d.polygon([(150, i * h), (190, i * h), (150, i * h + h)], fill=bg); d.rectangle([0, i * h + h - 7, W, i * h + h], fill=bg)
    a = d.textlength(name, font=f); b = d.textlength(tag, font=s); x = (W - a - b - 60) / 2
    d.text((x, i * h + h / 2 - 4), name, font=f, fill=fg, anchor='lm'); d.text((x + a + 60, i * h + h / 2 + 2), tag, font=s, fill=fg, anchor='lm')
im.save(G + '/art/boards.png')
