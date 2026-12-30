"""Write the Live TV window XML (list view, watching banner, guide grid) from the shared layout numbers."""
import os, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "livetv", "resources", "lib"))
import layout as L

OUT = sys.argv[1]
IS = lambda mode: "String.IsEqual(Window.Property(mode),%s)" % mode


def label(left, top, width, height, text, font="font12", color="kx_text_dim", align="left", extra="", cid=None, aligny="center"):
    return '''<control type="label"%s>
	<left>%d</left><top>%d</top><width>%d</width><height>%d</height>
	<align>%s</align><aligny>%s</aligny><font>%s</font><textcolor>%s</textcolor>
	<label>%s</label>%s
</control>''' % (' id="%d"' % cid if cid else "", left, top, width, height, align, aligny, font, color, text, extra)


def image(left, top, width, height, texture, color=None, border=None, extra="", cid=None):
    attrs = ""
    if border:
        attrs += ' border="%d"' % border
    if color:
        attrs += ' colordiffuse="%s"' % color
    return '''<control type="image"%s>
	<left>%d</left><top>%d</top><width>%d</width><height>%d</height>
	<texture%s>%s</texture>%s
</control>''' % (' id="%d"' % cid if cid else "", left, top, width, height, attrs, texture, extra)


def button(cid, left, top, width, text, nav, visible=None):
    return '''<control type="button" id="%d">
	<left>%d</left><top>%d</top><width>%d</width><height>62</height>
	<align>center</align><aligny>center</aligny><font>font12</font>
	<textcolor>kx_text_dim</textcolor><focusedcolor>FFFFFFFF</focusedcolor>
	<texturefocus border="24" colordiffuse="button_focus">lt_tile.png</texturefocus>
	<texturenofocus border="24" colordiffuse="kx_tile">lt_tile.png</texturenofocus>
	<label>%s</label>
	%s%s
</control>''' % (cid, left, top, width, text, nav, "\n\t<visible>%s</visible>" % visible if visible else "")


def kind(name):
    return "String.IsEqual(ListItem.Property(kind),%s)" % name


def tree_layout(width, height, focused, list_id):
    """Side panel row: a playlist name (opens / closes), a group inside it, or 'Add playlist'."""
    parts = []
    if focused:
        parts.append(image(0, 0, width, height - 4, "lt_tile.png", "kx_tile_focus", 24))
        parts.append(image(0, 0, width, height - 4, "lt_ring.png", "kx_accent", 24,
                           "\n\t<visible>Control.HasFocus(%d)</visible>" % list_id))
    white = "FFFFFFFF"
    # playlist header
    parts.append(label(22, 0, 30, height - 4, "+", "font13", "kx_accent",
                       extra="\n\t<visible>%s + String.IsEmpty(ListItem.Property(open))</visible>" % kind("pl")))
    parts.append(label(22, 0, 30, height - 4, "-", "font13", "kx_accent",
                       extra="\n\t<visible>%s + !String.IsEmpty(ListItem.Property(open))</visible>" % kind("pl")))
    parts.append(label(56, 0, width - 160, height - 4, "$INFO[ListItem.Label]", "font13", white,
                       extra="\n\t<visible>%s</visible>" % kind("pl")))
    parts.append(label(width - 110, 0, 92, height - 4, "$INFO[ListItem.Label2]", "font10", "kx_text_dim", "right",
                       extra="\n\t<visible>%s</visible>" % kind("pl")))
    # group inside the open playlist
    parts.append(label(56, 0, width - 150, height - 4, "$INFO[ListItem.Label]", "font12",
                       white if focused else "kx_text_dim", extra="\n\t<visible>%s</visible>" % kind("grp")))
    parts.append(label(width - 96, 0, 78, height - 4, "$INFO[ListItem.Label2]", "font10",
                       "kx_accent_soft" if focused else "kx_text_dim", "right",
                       extra="\n\t<visible>%s</visible>" % kind("grp")))
    # add playlist
    parts.append(label(22, 0, 30, height - 4, "+", "font13", "kx_accent_soft",
                       extra="\n\t<visible>%s</visible>" % kind("add")))
    parts.append(label(56, 0, width - 80, height - 4, "$INFO[ListItem.Label]", "font12", "kx_accent_soft",
                       extra="\n\t<visible>%s</visible>" % kind("add")))
    tag = "focusedlayout" if focused else "itemlayout"
    return '<%s width="%d" height="%d">\n%s\n</%s>' % (tag, width, height, "\n".join(parts), tag)


def item_layout(width, height, focused, list_id):
    """Channel / movie / series row, with what is on now underneath when known."""
    has_now = "!String.IsEmpty(ListItem.Property(two))"
    parts = [image(0, 0, width, height - 6, "lt_tile.png", "kx_tile_focus" if focused else "kx_tile", 24)]
    if focused:
        parts.append(image(0, 0, width, height - 6, "lt_ring.png", "kx_accent", 24,
                           "\n\t<visible>Control.HasFocus(%d)</visible>" % list_id))
    parts.append(label(14, 0, 74, height - 6, "$INFO[ListItem.Label2]", "font12",
                       "kx_accent_soft" if focused else "kx_text_dim", "center"))
    parts.append('''<control type="image">
	<left>98</left><top>13</top><width>96</width><height>60</height>
	<aspectratio>keep</aspectratio>
	<texture background="true">$INFO[ListItem.Icon]</texture>
</control>''')
    name_color = "FFFFFFFF" if focused else "FFE8ECF0"
    scroll = "\n\t<scroll>%s</scroll>" % ("true" if focused else "false")
    parts.append(label(214, 0, width - 270, height - 6, "$INFO[ListItem.Label]", "font13", name_color,
                       extra=scroll + "\n\t<visible>!%s</visible>" % has_now))
    parts.append(label(214, 6, width - 270, 44, "$INFO[ListItem.Label]", "font13", name_color,
                       extra=scroll + "\n\t<visible>%s</visible>" % has_now))
    parts.append(label(214, 46, width - 270, 34, "$INFO[ListItem.Property(now)]", "font10",
                       "kx_accent_soft" if focused else "kx_text_dim", extra="\n\t<visible>%s</visible>" % has_now))
    parts.append(image(width - 40, 35, 16, 16, "lt_dot.png", "kx_accent", 7,
                       "\n\t<visible>!String.IsEmpty(ListItem.Property(fav))</visible>"))
    tag = "focusedlayout" if focused else "itemlayout"
    return '<%s width="%d" height="%d">\n%s\n</%s>' % (tag, width, height, "\n".join(parts), tag)


def poster_layout(width, height, focused, list_id):
    """Movie / series tile: poster with the title under it."""
    pw, ph = width - 20, int((width - 20) * 1.5)
    parts = [image(10, 0, pw, ph, "lt_tile.png", "kx_tile", 20)]
    parts.append('''<control type="image">
	<left>%d</left><top>%d</top><width>%d</width><height>%d</height>
	<aspectratio>scale</aspectratio>
	<texture background="true">$INFO[ListItem.Icon]</texture>
</control>''' % (14, 4, pw - 8, ph - 8))
    parts.append(image(pw - 22, 14, 18, 18, "lt_dot.png", "kx_accent", 7,
                       "\n\t<visible>!String.IsEmpty(ListItem.Property(fav))</visible>"))
    if focused:
        parts.append(image(10, 0, pw, ph, "lt_ring.png", "kx_accent", 24,
                           "\n\t<visible>Control.HasFocus(%d)</visible>" % list_id))
    parts.append(label(12, ph + 4, pw - 4, 40, "$INFO[ListItem.Label]", "font10",
                       "FFFFFFFF" if focused else "kx_text_dim", "center",
                       "\n\t<scroll>%s</scroll>" % ("true" if focused else "false")))
    tag = "focusedlayout" if focused else "itemlayout"
    return '<%s width="%d" height="%d">\n%s\n</%s>' % (tag, width, height, "\n".join(parts), tag)


def fade(condition):
    return '<animation effect="fade" start="100" end="0" time="180" condition="%s">Conditional</animation>' % condition


NOOP = "<onup>noop</onup><ondown>noop</ondown><onleft>noop</onleft><onright>noop</onright>"
x = []
x.append('''<?xml version="1.0" encoding="UTF-8"?>
<!-- Live TV. Written by tools/livetv_xml.py: edit that, not this file. -->
<window>
<defaultcontrol always="true">%d</defaultcontrol>
<backgroundcolor>FF000000</backgroundcolor>
<controls>''' % L.C_GROUPS)
x.append(image(0, 0, 1920, 1080, "lt_white.png", "FF000000"))
# full-size picture for watching and behind the guide; the browse view has its own small preview
x.append('''<control type="videowindow">
	<left>0</left><top>0</top><width>1920</width><height>1080</height>
	<visible>Player.HasVideo + !%s</visible>
</control>''' % IS("list"))
x.append(image(0, 0, 1920, 1080, "lt_white.png", "E6000000",
               extra="\n\t<visible>Player.HasVideo + %s</visible>" % IS("guide")))
x.append('''<control type="button" id="%d">
	<left>-20</left><top>-20</top><width>4</width><height>4</height>
	<label></label><texturefocus></texturefocus><texturenofocus></texturenofocus>
	%s
</control>''' % (L.C_KEYS, NOOP))

# ------------------------------------------------------------------ browse view
x.append('<control type="group" id="10">\n' + fade("!" + IS("list")))
x.append(label(60, 24, 300, 60, "Live TV", "font32_title", "FFFFFFFF"))
x.append(label(480, 24, 760, 60, "$INFO[Window.Property(group)]", "font13", "kx_accent_soft"))
x.append(label(1090, 24, 520, 60, "$INFO[Window.Property(guide.status)]", "font10", "kx_text_dim", "right"))
x.append(label(1640, 24, 220, 60, "$INFO[System.Time]", "font32_title", "kx_text_dim", "right"))
sect = "!String.IsEmpty(Window.Property(xtream))"
_LIVE_C = "String.IsEqual(Window.Property(section),live)"
_BUF_B = "!String.IsEmpty(Window.Property(buf))"
ITEMS_RIGHT = ('<onright condition="%s + %s">%d</onright><onright condition="%s">%d</onright>'
               '<onright condition="%s">%d</onright><onright>%d</onright>') % (
    _LIVE_C, _BUF_B, L.C_CHANNELS_B, _LIVE_C, L.C_CHANNELS, _BUF_B, L.C_GRID_B, L.C_GRID)
x.append(button(L.C_LIVE, 40, 100, 136, "Live TV", "<onleft>noop</onleft><onright>%d</onright><onup>noop</onup><ondown>%d</ondown>" % (L.C_MOVIES, L.C_GROUPS), sect))
x.append(button(L.C_MOVIES, 182, 100, 136, "Movies", "<onleft>%d</onleft><onright>%d</onright><onup>noop</onup><ondown>%d</ondown>" % (L.C_LIVE, L.C_SERIES, L.C_GROUPS), sect))
x.append(button(L.C_SERIES, 324, 100, 136, "Series", "<onleft>%d</onleft>" % L.C_MOVIES + ITEMS_RIGHT + "<onup>noop</onup><ondown>%d</ondown>" % L.C_GROUPS, sect))
x.append(label(40, 100, 420, 62, "Playlists", "font13", "kx_text_dim", extra="\n\t<visible>String.IsEmpty(Window.Property(xtream))</visible>"))
for cid, left, name in ((L.C_LIVE, 40, "live"), (L.C_MOVIES, 182, "vod"), (L.C_SERIES, 324, "series")):
    x.append(image(left + 28, 164, 80, 4, "lt_white.png", "kx_accent",
                   extra="\n\t<visible>%s + String.IsEqual(Window.Property(section),%s)</visible>" % (sect, name)))
live = "String.IsEqual(Window.Property(section),live)"
ITEMS_DOWN = ITEMS_RIGHT.replace("onright", "ondown")
ITEMS_LEFT = ITEMS_RIGHT.replace("onright", "onleft")
GUIDE_SHOWN = "Control.IsVisible(%d)" % L.C_GUIDE
x.append(button(L.C_SEARCH, 1260, 100, 148, "Search", ITEMS_LEFT + '<onright condition="%s">%d</onright><onright>%d</onright><onup>noop</onup>' % (GUIDE_SHOWN, L.C_GUIDE, L.C_PLAYLISTS) + ITEMS_DOWN))
x.append(button(L.C_GUIDE, 1416, 100, 148, "Guide", "<onleft>%d</onleft><onright>%d</onright><onup>noop</onup>" % (L.C_SEARCH, L.C_PLAYLISTS) + ITEMS_DOWN, live))
x.append(button(L.C_PLAYLISTS, 1572, 100, 148, "Settings", '<onleft condition="%s">%d</onleft><onleft>%d</onleft><onright>%d</onright><onup>noop</onup>' % (GUIDE_SHOWN, L.C_GUIDE, L.C_SEARCH, L.C_REFRESH) + ITEMS_DOWN))
x.append(button(L.C_REFRESH, 1728, 100, 152, "Refresh", "<onleft>%d</onleft><onright>noop</onright><onup>noop</onup>" % L.C_PLAYLISTS + ITEMS_DOWN))
x.append('''<control type="list" id="%d">
	<left>40</left><top>176</top><width>420</width><height>864</height>
	<orientation>vertical</orientation>
	<onup condition="Control.IsVisible(%d)">%d</onup><onup>%d</onup><ondown>noop</ondown><onleft>noop</onleft>%s
	<scrolltime tween="sine" easing="out">150</scrolltime>
%s
%s
</control>''' % (L.C_GROUPS, L.C_LIVE, L.C_LIVE, L.C_PLAYLISTS, ITEMS_RIGHT,
                 tree_layout(420, 72, False, L.C_GROUPS), tree_layout(420, 72, True, L.C_GROUPS)))
x.append('<control type="group">\n' + fade("!" + live))
for cid, shown in ((L.C_CHANNELS, "String.IsEmpty(Window.Property(buf))"), (L.C_CHANNELS_B, _BUF_B)):
    x.append('''<control type="list" id="%d">
	<left>480</left><top>100</top><width>760</width><height>920</height>
	<orientation>vertical</orientation>
	<onleft>%d</onleft><onright>%d</onright><onup>noop</onup><ondown>noop</ondown>
	<scrolltime tween="sine" easing="out">150</scrolltime>
	<visible>%s</visible>
%s
%s
</control>''' % (cid, L.C_GROUPS, L.C_SEARCH, shown,
                     item_layout(760, 92, False, cid), item_layout(760, 92, True, cid)))
x.append('</control>')
x.append('<control type="group">\n' + fade(live))
for cid, shown in ((L.C_GRID, "String.IsEmpty(Window.Property(buf))"), (L.C_GRID_B, _BUF_B)):
    x.append('''<control type="panel" id="%d">
	<left>480</left><top>100</top><width>760</width><height>930</height>
	<orientation>vertical</orientation>
	<onleft>%d</onleft><onright>%d</onright><onup>noop</onup><ondown>noop</ondown>
	<scrolltime tween="sine" easing="out">180</scrolltime>
	<visible>%s</visible>
%s
%s
</control>''' % (cid, L.C_GROUPS, L.C_SEARCH, shown,
                     poster_layout(190, 310, False, cid), poster_layout(190, 310, True, cid)))
x.append('</control>')
x.append('''<control type="label">
	<left>510</left><top>120</top><width>700</width><height>220</height>
	<aligny>top</aligny><wrapmultiline>true</wrapmultiline><font>font13</font><textcolor>kx_text_dim</textcolor>
	<label>$INFO[Window.Property(empty)]</label>
	<visible>!String.IsEmpty(Window.Property(empty))</visible>
</control>''')
# info pane: preview picture on top, then what is on
x.append('<control type="group">\n<left>1260</left><top>176</top>\n<visible>Player.HasVideo | !String.IsEmpty(Window.Property(ch.name)) | !String.IsEmpty(Window.Property(pane.keep))</visible>')
x.append(image(0, 0, 620, 864, "lt_tile.png", "kx_tile", 24))
x.append(image(10, 10, 600, 338, "lt_white.png", "FF000000"))
x.append('''<control type="image">
	<left>160</left><top>84</top><width>300</width><height>190</height>
	<aspectratio>keep</aspectratio>
	<texture background="true">$INFO[Window.Property(ch.logo)]</texture>
	<visible>!Player.HasVideo</visible>
</control>''')
x.append('''<control type="videowindow">
	<left>10</left><top>10</top><width>600</width><height>338</height>
	<visible>Player.HasVideo</visible>
</control>''')
x.append(label(30, 352, 560, 34, "$INFO[Window.Property(playing.name),Playing:   ,]", "font10", "kx_accent",
               extra="\n\t<visible>Player.HasVideo</visible>"))
x.append(label(30, 388, 560, 54, "$INFO[Window.Property(ch.name)]", "font32_title", "FFFFFFFF", extra="\n\t<scroll>true</scroll>"))
x.append(label(30, 446, 560, 36, "$INFO[Window.Property(info.h1)]", "font10", "kx_accent"))
x.append(image(30, 486, L.PANE_BAR_W, 6, "lt_white.png", "kx_edge",
               extra="\n\t<visible>String.StartsWith(Window.Property(info.h1),NOW)</visible>"))
x.append(image(30, 486, 4, 6, "lt_white.png", "kx_accent", cid=L.C_PANE_BAR))
x.append(label(30, 498, 560, 48, "$INFO[Window.Property(info.t1)]", "font13", "FFFFFFFF", extra="\n\t<scroll>true</scroll>"))
x.append('''<control type="textbox">
	<left>30</left><top>550</top><width>560</width><height>150</height>
	<font>font12</font><textcolor>kx_text_dim</textcolor>
	<label>$INFO[Window.Property(info.d1)]</label>
	<autoscroll delay="6000" time="3000" repeat="8000">true</autoscroll>
</control>''')
x.append(label(30, 710, 560, 36, "$INFO[Window.Property(info.h2)]", "font10", "kx_text_dim"))
x.append(label(30, 746, 560, 46, "$INFO[Window.Property(info.t2)]", "font13", "FFE8ECF0", extra="\n\t<scroll>true</scroll>"))
x.append(label(30, 804, 560, 44, "$INFO[Window.Property(hint)]", "font10", "kx_text_dim", "center"))
x.append('</control>')
x.append('</control>')

# ------------------------------------------------------------------ guide
x.append('<control type="group" id="20">\n' + fade("!" + IS("guide")))
x.append(label(60, 24, 700, 60, "Programme guide", "font32_title", "FFFFFFFF"))
x.append(label(L.GRID_X, 84, 800, 44, "$INFO[Window.Property(g.day)]", "font12", "kx_accent_soft"))
x.append(label(1640, 24, 220, 60, "$INFO[System.Time]", "font32_title", "kx_text_dim", "right"))
x.append(label(900, 24, 720, 60, "$INFO[Window.Property(guide.status)]", "font10", "kx_text_dim", "right"))
for i in range(L.SLOTS):
    x.append(label(L.GRID_X + i * L.SLOT_W, 136, L.SLOT_W, 48, "", "font12", "kx_text_dim", cid=L.time_id(i)))
    x.append(image(L.GRID_X + i * L.SLOT_W - 4, L.GRID_Y - 8, 1, L.ROWS * L.ROW_H, "lt_white.png", "kx_edge"))
for r in range(L.ROWS):
    y = L.GRID_Y + r * L.ROW_H
    x.append('<control type="group" id="%d">\n<left>%d</left><top>%d</top>' % (L.row_id(r), L.NAME_X, y))
    x.append(image(0, 0, L.NAME_W, L.CELL_H, "lt_tile.png", "kx_rail", 24))
    x.append('''<control type="image" id="%d">
	<left>12</left><top>18</top><width>74</width><height>52</height>
	<aspectratio>keep</aspectratio>
	<texture background="true"></texture>
</control>''' % L.row_logo_id(r))
    x.append(label(98, 0, L.NAME_W - 110, L.CELL_H, "", "font12", "FFE8ECF0", cid=L.row_name_id(r)))
    x.append('</control>')
    for c in range(L.CELLS):
        x.append('<control type="group" id="%d">\n<left>%d</left><top>%d</top>' % (L.cell_id(r, c), L.GRID_X + c * 240, y))
        x.append(image(0, 0, 230, L.CELL_H, "lt_tile.png", "kx_tile", 24, cid=L.cell_bg_id(r, c)))
        x.append(label(14, 0, 200, L.CELL_H, "", "font12", "FFE8ECF0", cid=L.cell_label_id(r, c)))
        x.append('</control>')
x.append(image(L.GRID_X, L.GRID_Y, 230, L.CELL_H, "lt_ring.png", "kx_accent", 24, cid=L.C_CURSOR))
x.append(image(L.GRID_X, L.GRID_Y - 8, 3, L.ROWS * L.ROW_H + 4, "lt_white.png", "kx_accent", cid=L.C_NOWLINE))
dy = L.GRID_Y + L.ROWS * L.ROW_H + 10
x.append(image(60, dy, 1800, 1050 - dy, "lt_tile.png", "kx_rail", 24))
x.append(label(90, dy + 14, 1100, 40, "$INFO[Window.Property(g.channel)]$INFO[Window.Property(g.time),      ,]", "font12", "kx_accent"))
x.append(label(90, dy + 54, 1700, 56, "$INFO[Window.Property(g.title)]", "font32_title", "FFFFFFFF", extra="\n\t<scroll>true</scroll>"))
x.append('''<control type="textbox">
	<left>90</left><top>%d</top><width>1700</width><height>%d</height>
	<font>font12</font><textcolor>kx_text_dim</textcolor>
	<label>$INFO[Window.Property(g.desc)]</label>
</control>''' % (dy + 114, 1050 - dy - 130))
x.append(label(1200, dy + 14, 630, 40, "OK to watch   -   Back to close", "font10", "kx_text_dim", "right"))
x.append('</control>')

# ------------------------------------------------------------------ watching bar (info + options)
shown = "[%s + !String.IsEmpty(Window.Property(banner))]" % IS("full")
x.append('<control type="group" id="30">\n' + fade("!" + shown))
x.append(image(0, 770, 1920, 310, "lt_white.png", "E6000000"))
x.append(image(0, 770, 1920, 3, "lt_white.png", "kx_accent"))
x.append('''<control type="image">
	<left>60</left><top>806</top><width>230</width><height>150</height>
	<aspectratio>keep</aspectratio>
	<texture background="true">$INFO[Window.Property(banner.logo)]</texture>
</control>''')
x.append(label(330, 790, 1200, 60, "[COLOR kx_accent]$INFO[Window.Property(banner.num)][/COLOR]   $INFO[Window.Property(banner.name)]", "font32_title", "FFFFFFFF"))
x.append(label(1400, 790, 460, 60, "$INFO[System.Time]", "font32_title", "kx_text_dim", "right"))
x.append(label(330, 854, 1400, 48, "$INFO[Window.Property(banner.now)]", "font13", "FFE8ECF0"))
x.append(image(330, 908, L.OSD_BAR_W, 6, "lt_white.png", "kx_edge"))
x.append(image(330, 908, 4, 6, "lt_white.png", "kx_accent", cid=L.C_OSD_BAR))
x.append(label(330, 922, 1400, 44, "$INFO[Window.Property(banner.next)]", "font12", "kx_text_dim"))
names = ["Channels", "Guide", "$INFO[Window.Property(osd.fav)]", "Audio / subtitles", "Stop"]
for n, cid in enumerate(L.C_OSD):
    left = "<onleft>%d</onleft>" % L.C_OSD[n - 1] if n else "<onleft>noop</onleft>"
    right = "<onright>%d</onright>" % L.C_OSD[n + 1] if n + 1 < len(L.C_OSD) else "<onright>noop</onright>"
    b = button(cid, 330 + n * 232, 986, 222, names[n], left + right + "<onup>noop</onup><ondown>noop</ondown>")
    x.append(b)
x.append(label(60, 986, 250, 62, "OK  options", "font10", "kx_text_dim", "center"))
x.append(label(1500, 986, 360, 62, "Up / Down  change channel", "font10", "kx_text_dim", "right"))
x.append('</control>')
x.append('</controls>\n</window>\n')
os.makedirs(os.path.dirname(OUT), exist_ok=True)
with open(OUT, "w", encoding="utf-8") as f:
    f.write("\n".join(x))
print("wrote", OUT)
