# Content changes (skin, trimmed addons, defaults). Run by build.py inside its namespace.
# 1. drop parts KodiX has no use for
manifest = read(os.path.join(A, "system", "addon-manifest.xml"))
for addon in ("resource.images.weathericons.default", "webinterface.default", "service.xbmc.versioncheck"):
    shutil.rmtree(os.path.join(A, "addons", addon))
    manifest, n = re.subn(r"[ \t]*<addon[^>]*>%s</addon>\r?\n" % re.escape(addon), "", manifest)
    assert n == 1, addon
write(os.path.join(A, "system", "addon-manifest.xml"), manifest)

# 2. defaults: allow installs from zip without digging through settings
p = os.path.join(A, "system", "settings", "settings.xml")
s = read(p)
s = sub_once(s, '''<setting id="addons.unknownsources" type="boolean" label="36615" help="36616">
          <level>0</level>
          <default>false</default>''', '''<setting id="addons.unknownsources" type="boolean" label="36615" help="36616">
          <level>0</level>
          <default>true</default>''')
write(p, s)

# 3. skin
shutil.copy(os.path.join(WORK, "skin", "Home.xml"), os.path.join(SK, "xml", "Home.xml"))
p = os.path.join(SK, "xml", "Variables.xml")
s = read(p)
var = '''	<variable name="RailHint">
		<value condition="Control.HasFocus(701)">Home</value>
		<value condition="Control.HasFocus(707)">Live TV</value>
		<value condition="Control.HasFocus(702)">Search addons</value>
		<value condition="Control.HasFocus(706)">Back to what's playing</value>
		<value condition="Control.HasFocus(704)">Settings</value>
		<value condition="Control.HasFocus(705)">Power</value>
	</variable>
	<variable name="UpdatesHint">
		<value condition="Integer.IsGreater(System.AddonUpdateCount,0)">$INFO[System.AddonUpdateCount] ready to install</value>
		<value>Addons with new versions</value>
	</variable>
</includes>'''
i = s.rindex("</includes>")
write(p, s[:i] + var + s[i + len("</includes>"):])

cdir = os.path.join(SK, "colors")
base = read(os.path.join(cdir, "defaults.xml"))
for f in os.listdir(cdir):
    os.remove(os.path.join(cdir, f))
THEMES = {  # file name (shown in the colour picker) -> neon accent, soft accent
    "defaults": ("8B3DFF", "C2A6FF"),      # violet, taken from the logo
    "cyan": ("00E5FF", "8AF4FF"),
    "green": ("39FF14", "A9FF99"),
    "pink": ("FF2BD6", "FF9BEB"),
    "orange": ("FF7A00", "FFBE85"),
    "red": ("FF1744", "FF8FA3"),
    "gold": ("FFD400", "FFEB85"),
}


def shade(hexrgb, k):
    return "".join("%02X" % int(int(hexrgb[i:i + 2], 16) * k) for i in (0, 2, 4))


for fname, (acc, soft) in THEMES.items():
    s = base
    vals = {"primary_background": "FF000000", "secondary_background": "33" + acc, "dialog_tint": "FF0B0E12",
            "background": "FF000000", "blue": "FF" + soft, "button_focus": "FF" + shade(acc, 0.5),
            "button_alt_focus": "80" + shade(acc, 0.5), "selected": "FF" + soft}
    for name, val in vals.items():
        s, n = re.subn(r'(<color name="%s">)[0-9A-Fa-f]{8}(</color>)' % name, r"\g<1>%s\g<2>" % val, s)
        assert n == 1, name
    extra = "".join('\t<color name="%s">%s</color>\n' % kv for kv in [
        ("kx_bg", "FF000000"), ("kx_rail", "FF07060B"), ("kx_tile", "FF0E0C14"), ("kx_tile_focus", "FF" + shade(acc, 0.14)),
        ("kx_edge", "30FFFFFF"), ("kx_accent", "FF" + acc), ("kx_accent_soft", "FF" + soft), ("kx_text_dim", "FFA9B4C0")])
    s = sub_once(s, "</colors>", extra + "</colors>")
    write(os.path.join(cdir, fname + ".xml"), s)

p = os.path.join(SK, "addon.xml")
s = read(p)
s = sub_once(s, 'name="Estuary"', 'name="%s"' % APP)
write(p, s)


# 5. wording: the app calls itself KodiX (the credit line for the Kodi Foundation stays as written)
for po in (os.path.join(A, "addons", "resource.language.en_gb", "resources", "strings.po"),
           os.path.join(SK, "language", "resource.language.en_gb", "strings.po")):
    out, n = [], 0
    for line in read(po).split("\n"):
        if line.startswith("msgid ") and "Kodi" in line and "Foundation" not in line:
            new = re.sub(r"\bKodi\b", APP, line)
            n += new != line
            line = new
        out.append(line)
    write(po, "\n".join(out))
    print("wording", os.path.basename(os.path.dirname(os.path.dirname(po))), n)

# 6. bundled Live TV addon (optional in the manifest, so a fault in it can never stop the app starting)
LT = os.path.join(A, "addons", "script.vanta.livetv")
shutil.copytree(os.path.join(WORK, "livetv"), LT, ignore=shutil.ignore_patterns("__pycache__"))
p = os.path.join(A, "system", "addon-manifest.xml")
s = read(p)
s = sub_once(s, "</addons>", '  <addon optional="true">script.vanta.livetv</addon>\n</addons>')
write(p, s)

# 7. fonts: the skin's own font has no Arabic, Chinese, Japanese or Korean, so names in those scripts showed as
#    boxes. Use the engine's bundled wide-coverage font for the default font set instead.
p = os.path.join(SK, "xml", "Font.xml")
s = read(p)
head, rest = s.split('<fontset id="Arial"', 1)
count = head.count("NotoSans-Regular.ttf")
assert count > 20, count
write(p, head.replace("NotoSans-Regular.ttf", "arial.ttf") + '<fontset id="Arial"' + rest)
print("fonts switched", count)

# 8. faster start: on first launch (and after every update) the app unpacks all of its files, so fewer files
#    means a quicker start. These parts are only used on desktops or for retro games.
PY = os.path.join(A, "python3.11", "lib", "python3.11")
gone = 0
for part in ("ensurepip", "idlelib", "tkinter", "turtledemo", "lib2to3", "pydoc_data"):
    path = os.path.join(PY, part)
    gone += sum(len(f) for _, _, f in os.walk(path))
    shutil.rmtree(path)
os.remove(os.path.join(PY, "turtle.py"))
manifest = read(os.path.join(A, "system", "addon-manifest.xml"))
for addon in ("game.controller.keyboard", "game.controller.mouse", "game.controller.snes"):
    path = os.path.join(A, "addons", addon)
    gone += sum(len(f) for _, _, f in os.walk(path))
    shutil.rmtree(path)
    manifest, n = re.subn(r"[ \t]*<addon[^>]*>%s</addon>\r?\n" % re.escape(addon), "", manifest)
    assert n == 1, addon
write(os.path.join(A, "system", "addon-manifest.xml"), manifest)
print("start-up files removed", gone)

# 9. fonts for Indian scripts, Thai, Sinhala and Ethiopic, merged into the wide-coverage font (see merge_fonts.py)
shutil.copy(os.path.join(WORK, "fonts", "arial_merged.ttf"), os.path.join(A, "media", "Fonts", "arial.ttf"))
shutil.copy(os.path.join(WORK, "fonts", "noto_indic_license.txt"), os.path.join(A, "media", "Fonts", "noto_license.txt"))
