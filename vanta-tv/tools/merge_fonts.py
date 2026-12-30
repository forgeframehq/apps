"""Add the Noto fonts for Indian scripts, Thai, Sinhala and Ethiopic to the engine's wide-coverage font.

Kodi draws all text with one font file and has no fallback to a second one, so the scripts have to live in
the same file. Usage: merge_fonts.py <base arial.ttf> <folder of script fonts> <output ttf>
"""
import glob, os, sys, tempfile
from fontTools.ttLib import TTFont
from fontTools.ttLib.scaleUpem import scale_upem
from fontTools.merge import Merger, Options

def tidy_layout(font, keep_shared):
    """Make the shaping tables mergeable: no 'required feature' slots, and (for added fonts) no generic
    DFLT/latn script entries, which the base font already has."""
    for tag in ("GSUB", "GPOS"):
        if tag not in font or not font[tag].table.ScriptList:
            continue
        records = font[tag].table.ScriptList.ScriptRecord
        if not keep_shared:
            records[:] = [r for r in records if r.ScriptTag not in ("DFLT", "latn")]
            font[tag].table.ScriptList.ScriptCount = len(records)
        for rec in records:
            systems = [rec.Script.DefaultLangSys] + [l.LangSys for l in rec.Script.LangSysRecord]
            for sys_ in systems:
                if sys_ is not None and sys_.ReqFeatureIndex != 0xFFFF:
                    sys_.FeatureIndex.insert(0, sys_.ReqFeatureIndex)
                    sys_.FeatureCount = len(sys_.FeatureIndex)
                    sys_.ReqFeatureIndex = 0xFFFF


base_path, folder, out_path = sys.argv[1:4]
base = TTFont(base_path)
upem = base["head"].unitsPerEm
tmp = tempfile.mkdtemp()
paths = []
b = os.path.join(tmp, "base.ttf")
for tag in ("vhea", "vmtx", "DSIG"):
    if tag in base:
        del base[tag]
tidy_layout(base, keep_shared=True)
base.save(b)
paths.append(b)
SCRIPTS = ["devanagari", "tamil", "malayalam", "telugu", "kannada", "bengali", "gujarati", "gurmukhi", "oriya",
           "thai", "sinhala", "ethiopic"]
for script in SCRIPTS:
    src = glob.glob(os.path.join(folder, script, "package", "files", "*-%s-400-normal.woff2" % script))
    assert len(src) == 1, (script, src)
    font = TTFont(src[0])
    font.flavor = None
    for tag in ("fpgm", "prep", "cvt ", "hdmx", "VDMX", "LTSH", "DSIG", "vhea", "vmtx", "gasp", "meta", "STAT", "MVAR", "HVAR", "avar", "fvar", "gvar"):
        if tag in font:
            del font[tag]
    glyf = font["glyf"]
    for name in glyf.keys():
        glyf[name].removeHinting()
    tidy_layout(font, keep_shared=False)
    scale_upem(font, upem)
    p = os.path.join(tmp, script + ".ttf")
    font.save(p)
    paths.append(p)
    print(script, len(font.getBestCmap()), "characters")
merged = Merger(options=Options(drop_tables=["vhea", "vmtx"])).merge(paths)
# keep the base font's line metrics so existing text sits exactly where it did before
ref = TTFont(base_path)
for field in ("ascent", "descent", "lineGap"):
    setattr(merged["hhea"], field, getattr(ref["hhea"], field))
for field in ("sTypoAscender", "sTypoDescender", "sTypoLineGap", "usWinAscent", "usWinDescent", "fsSelection"):
    setattr(merged["OS/2"], field, getattr(ref["OS/2"], field))
merged.save(out_path)
print("merged glyphs:", len(merged.getGlyphOrder()), "size MB:", round(os.path.getsize(out_path) / 1e6, 2))
