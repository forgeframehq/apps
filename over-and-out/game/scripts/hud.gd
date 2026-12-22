class_name Hud
extends Control
## Everything on the glass: score strip, thumb controls, timing, field map, and every screen before and after a match.

signal swiped(dir: Vector2, tap: bool)       # screen direction, y down
signal shot(up: bool)                        # DRIVE or LOFT pressed; the joystick says where
signal option_changed

const INK := Color("0b1f2e"); const CREAM := Color("fff4dc"); const GOLD := Color("f6c04a"); const CORAL := Color("e4572e"); const TEAL := Color("1c7fa8"); const MINT := Color("59dd7a")
const PACES := ["Gentle", "Club", "Fierce"]
const BALL_TIPS := {"FAST": "Quick and straight", "OUTSWING": "Curves away late", "INSWING": "Curves in late", "CUTTER": "Jags away off the pitch", "SLOWER": "Fools the swing"}
var bold: Font = load("res://art/BarlowCondensed-ExtraBold.ttf")
var semi: Font = load("res://art/BarlowCondensed-SemiBold.ttf")
var m: Node                                  # the match
var stick := Vector2.ZERO                    # -1..1, y down
var loft := false
var playing := false
var screen := ""
var banner := ""; var banner_sub := ""; var banner_t := 0.0; var banner_c := GOLD
var timing := 0.0; var timing_word := ""; var timing_t := 0.0
var chip := ""; var chip_t := 0.0
var hint := ""
var trace: PackedVector2Array = []; var trace_t := 0.0
var _stick_id := -1; var _stick_at := Vector2.ZERO
var _swipe_id := -1; var _swipe_from := Vector2.ZERO; var _swipe_done := false
var _root: Control
var _sheet: PanelContainer
var _pads := Vector4.ZERO
var _ctl := 0.0; var _bowl := 0.0; var _clock := 0.0
var _press := [0.0, 0.0]

func _ready() -> void:
	mouse_filter = Control.MOUSE_FILTER_IGNORE; _fit(); get_viewport().size_changed.connect(_fit)

func _fit() -> void: position = Vector2.ZERO; size = get_viewport_rect().size

func _insets() -> void:                       # keep clear of camera cut-outs
	var win := Vector2(DisplayServer.window_get_size()); var safe := DisplayServer.get_display_safe_area()
	if win.x < 1.0 or safe.size.x <= 0 or OS.get_name() != "Android": return
	var k := size.x / win.x
	_pads = Vector4(clampf(safe.position.x * k, 0, 120), clampf(safe.position.y * k, 0, 60), clampf((win.x - safe.end.x) * k, 0, 120), clampf((win.y - safe.end.y) * k, 0, 60))

# ------------------------------------------------------------------ touch
func stick_home() -> Vector2: return Vector2(158 + _pads.x, size.y - 176 - _pads.w)
func loft_home() -> Vector2: return Vector2(size.x - 132 - _pads.z, size.y - 180 - _pads.w)
func drive_home() -> Vector2: return loft_home() - Vector2(190, 0)
func _unhandled_input(e: InputEvent) -> void:
	if not playing: return
	if e is InputEventScreenTouch:
		if e.pressed:
			if m.cut == "intro" and m.cut_t > 0.4: m.cut_t = 2.6
			for i in 2:
				var d: Vector2 = (e.position - [drive_home(), loft_home()][i]).abs()
				if d.x < 94 and d.y < 90: _press[i] = 0.22; shot.emit(i == 1); return
			if e.position.x < size.x * 0.40 and _stick_id < 0:
				_stick_id = e.index
				_stick_at = stick_home() if e.position.distance_to(stick_home()) < 170 else e.position
				_drag_stick(e.position)
			elif _swipe_id < 0 and m.user_bats:
				_swipe_id = e.index; _swipe_from = e.position; _swipe_done = false; trace = [e.position]
		else:
			if e.index == _stick_id: _stick_id = -1; stick = Vector2.ZERO
			elif e.index == _swipe_id:
				_swipe_id = -1; trace_t = 0.35
				if not _swipe_done and e.position.distance_to(_swipe_from) < 40: swiped.emit(Vector2.DOWN, true)
	elif e is InputEventScreenDrag:
		if e.index == _stick_id: _drag_stick(e.position)
		elif e.index == _swipe_id:
			trace.append(e.position)
			if trace.size() > 24: trace.remove_at(0)
			var d: Vector2 = e.position - _swipe_from
			if not _swipe_done and d.length() > 52.0:         # play as soon as the direction is clear, not when the finger lifts
				_swipe_done = true; trace_t = 0.35; swiped.emit(d.normalized(), false)

func _drag_stick(p: Vector2) -> void: stick = ((p - _stick_at) / 78.0).limit_length(1.0)

# ------------------------------------------------------------------ messages
func shout(t: String, sub := "", c := GOLD, secs := 1.8) -> void: banner = t; banner_sub = sub; banner_c = c; banner_t = secs
func show_timing(word: String, e: float) -> void: timing_word = word; timing = clampf(e, -1.4, 1.4); timing_t = 1.7
func show_chip(t: String, secs := 2.2) -> void: chip = t; chip_t = secs

func _process(dt: float) -> void:
	var real := dt / maxf(Engine.time_scale, 0.01)
	_press[0] -= real; _press[1] -= real; banner_t -= real; timing_t -= real; chip_t -= real; _clock += real
	if _swipe_id < 0: trace_t -= real
	_insets(); queue_redraw()

# ------------------------------------------------------------------ drawing
func _plate(r: Rect2, c: Color, rad := 12.0) -> void:
	var s := StyleBoxFlat.new(); s.bg_color = c; s.set_corner_radius_all(int(rad)); s.anti_aliasing = true; draw_style_box(s, r)

func _txt(f: Font, p: Vector2, t: String, s: int, c: Color, al := 0) -> float:      # al: 0 left, 1 centre, 2 right; p = baseline
	var w := f.get_string_size(t, HORIZONTAL_ALIGNMENT_LEFT, -1, s).x
	draw_string(f, p - Vector2(w * al * 0.5, 0), t, HORIZONTAL_ALIGNMENT_LEFT, -1, s, c); return w

func _arrow(a: Vector2, b: Vector2, c: Color, w := 8.0) -> void:
	var d := (b - a).normalized(); draw_line(a, b - d * w * 1.6, c, w, true); var n := d.orthogonal()
	draw_colored_polygon([b, b - d * w * 2.6 + n * w * 1.7, b - d * w * 2.6 - n * w * 1.7], c)

func _draw() -> void:
	if not playing: return
	var intro: bool = m.cut == "intro"
	if intro: _banner(); return
	_ctl = move_toward(_ctl, 1.0 if m.wants_touch() else 0.0, 0.10)
	_timing_panel(); _score()
	if _ctl > 0.02:
		draw_set_transform(Vector2(0, (1.0 - _ctl) * 300.0)); _joystick()
		_shot_button(drive_home(), "DRIVE", false); _shot_button(loft_home(), "LOFT", true); draw_set_transform(Vector2.ZERO)
	if m.state in [m.HIT, m.DEAD] and not m.hit_path.is_empty(): _map()
	if trace.size() > 1 and (trace_t > 0.0 or _swipe_id >= 0):
		for i in range(1, trace.size()): draw_line(trace[i - 1], trace[i], Color(1, 1, 1, 0.7 * float(i) / trace.size()), 2.0 + 6.0 * i / trace.size(), true)
	if chip_t > 0.0:
		var w := semi.get_string_size(chip, HORIZONTAL_ALIGNMENT_LEFT, -1, 27).x + 40; var a := minf(1.0, chip_t * 3.0)
		_glass(Rect2(38 + _pads.x, 128 + _pads.y, w, 44), 12, a); _txt(semi, Vector2(58 + _pads.x, 159 + _pads.y), chip, 27, Color(PAPER, a))
	if banner_t > 0.0: _banner()
	if hint != "" and banner_t <= 0.0:
		var w := semi.get_string_size(hint, HORIZONTAL_ALIGNMENT_LEFT, -1, 27).x + 48
		_glass(Rect2(size.x / 2 - w / 2, 26 + _pads.y, w, 48), 14); _txt(semi, Vector2(size.x / 2, 59 + _pads.y), hint, 27, PAPER, 1)

const PAPER := Color("f3f5f4"); const GLASS := Color(0.055, 0.070, 0.075, 0.84); const EDGE := Color(0.80, 0.86, 0.84, 0.42); const LIME := Color("4be38c"); const AMBER := Color("f2a93b")

## Dark glass panel with a fine pale edge: every control sits on one.
func _glass(r: Rect2, rad: int, a := 1.0, edge := EDGE, wide := 2) -> void:
	var s := StyleBoxFlat.new(); s.bg_color = Color(GLASS, GLASS.a * a); s.set_corner_radius_all(rad); s.set_border_width_all(wide); s.border_color = Color(edge, edge.a * a); s.anti_aliasing = true
	s.shadow_color = Color(0, 0, 0, 0.28 * a); s.shadow_size = 6; draw_style_box(s, r)

## The marker sets off as the ball comes; press as it crosses the bright part. After the shot it stays where you pressed.
func _timing_panel() -> void:
	var r := Rect2(38 + _pads.x, 24 + _pads.y, 330, 88); _glass(r, 14); _txt(semi, r.position + Vector2(20, 36), "TIMING", 28, PAPER)
	var x := r.position.x + 20; var y := r.position.y + 52; var w := r.size.x - 40; var live: bool = m.user_bats and m.state in [m.RUNUP, m.FLIGHT] and not m.played
	for s: Array in [[0.0, 0.20, Color("2f8f57")], [0.20, 0.40, Color("3bb36c")], [0.40, 0.62, Color("5cf29b")], [0.62, 0.82, AMBER], [0.82, 1.0, Color("7a5a26")]]:
		var on := 1.0 if s[0] == 0.40 or timing_t > 0.0 else 0.88
		draw_rect(Rect2(x + w * s[0], y, w * (s[1] - s[0]) - 2.5, 18), Color(s[2], on))
	var at := -1.0
	if live: at = 0.51 - (m.swipe_in() + m.opts["lag"] * 0.001) * 1.7
	elif timing_t > 0.0: at = 0.51 + clampf(timing * (0.11 if absf(timing) < 1.0 else 0.13), -0.5, 0.47) * (1.0 if absf(timing) <= 1.0 else 3.0)
	if at > -0.05 and (live or timing_t > 0.0): var mx := x + w * clampf(at, 0.0, 0.995); draw_rect(Rect2(mx - 3.5, y - 7, 7, 32), Color(0, 0, 0, 0.5)); draw_rect(Rect2(mx - 2.5, y - 6, 5, 30), Color.WHITE)
	if timing_t > 0.0 and not live: _txt(bold, r.position + Vector2(r.size.x - 20, 37), timing_word, 29, LIME if timing_word in ["PERFECT", "GOOD"] else AMBER, 2)

func _score() -> void:                                        # one slim strip along the foot of the screen
	var team: Dictionary = Player.TEAM[m.bat_team()]; var bits: Array[String] = []
	if m.mode == "nets":
		var sum := 0.0
		for e: float in m.errs: sum += e
		var ms := int(sum / maxi(1, m.errs.size()) * 1000.0)
		bits = ["PRACTICE", "PRESS AS THE MARKER TURNS BRIGHT GREEN" if m.errs.is_empty() else ("LATELY RIGHT ON TIME" if absi(ms) < 15 else "LATELY %d MS %s" % [absi(ms), "EARLY" if ms < 0 else "LATE"])]
	else: bits = ["%s  %d/%d" % [team["name"], m.runs, m.wickets], "%d.%d OV" % [m.balls / 6, m.balls % 6], "TARGET %d" % m.target, "NEED %d OFF %d" % [maxi(0, m.target - m.runs), 6 - m.balls]]
	var w := 70.0
	for i in bits.size(): w += (bold if i == 0 else semi).get_string_size(bits[i], HORIZONTAL_ALIGNMENT_LEFT, -1, 32 if i == 0 else 29).x + (34 if i > 0 else 0)
	var x := size.x / 2 - w / 2; var y := size.y - 66 - _pads.w; var h := 50.0; var k := 16.0
	draw_colored_polygon([Vector2(x + k, y), Vector2(x + w + k, y), Vector2(x + w, y + h), Vector2(x, y + h)], Color(0.05, 0.065, 0.07, 0.92))
	draw_colored_polygon([Vector2(x + k - 12, y), Vector2(x + k, y), Vector2(x, y + h), Vector2(x - 12, y + h)], LIME); draw_colored_polygon([Vector2(x + w + k, y), Vector2(x + w + k + 12, y), Vector2(x + w + 12, y + h), Vector2(x + w, y + h)], AMBER)
	var c := x + 42
	for i in bits.size():
		if i > 0: draw_circle(Vector2(c + 17, y + h / 2), 3.5, Color(PAPER, 0.8), true, -1, true); c += 34
		c += _txt(bold if i == 0 else semi, Vector2(c, y + 37), bits[i], 32 if i == 0 else 29, PAPER)

func _joystick() -> void:
	var c := stick_home(); var r := 98.0
	draw_circle(c, r + 3, Color(EDGE, 0.5), true, -1, true); draw_circle(c, r, Color(GLASS, 0.80), true, -1, true)
	for a in 4:
		var d := Vector2.RIGHT.rotated(a * PI / 2); var p := c + d * 76; var n := d.orthogonal(); var lit := stick.dot(d) > 0.5
		draw_colored_polygon([p + d * 9, p + n * 9, p - n * 9], LIME if lit else Color(PAPER, 0.95))
	var k := c + stick * 44; draw_circle(k + Vector2(0, 3), 39, Color(0, 0, 0, 0.35), true, -1, true); draw_circle(k, 38, Color(0.56, 0.58, 0.58), true, -1, true); draw_circle(k - Vector2(0, 3), 34, Color(0.64, 0.66, 0.66), true, -1, true)
	if m.save["played"] < 3: _txt(semi, c + Vector2(0, -116), "AIM" if m.state == m.FLIGHT else "MOVE", 25, Color(PAPER, 0.9), 1)

func _shot_button(c: Vector2, word: String, up: bool) -> void:
	var held: float = _press[1 if up else 0]; var r := Rect2(c - Vector2(82, 70), Vector2(164, 140))
	if held > 0.0: r = r.grow(-4)
	_glass(r, 30, 1.0, LIME if held > 0.0 else EDGE, 4 if held > 0.0 else 2); _batter_icon(c + Vector2(0, -22), up); _txt(bold, c + Vector2(0, 52), word, 33, PAPER, 1)

## Our own little batter, drawn limb by limb: low bat through the line, or hands high with the ball going up.
func _batter_icon(o: Vector2, up: bool) -> void:
	var L := func(a: Vector2, b: Vector2, w: float) -> void: draw_line(o + a, o + b, PAPER, w, true); draw_circle(o + a, w / 2, PAPER, true, -1, true); draw_circle(o + b, w / 2, PAPER, true, -1, true)
	if up:
		L.call(Vector2(-6, -12), Vector2(-9, 8), 12); L.call(Vector2(-8, 9), Vector2(-20, 32), 7); L.call(Vector2(-8, 9), Vector2(6, 20), 7); L.call(Vector2(6, 20), Vector2(5, 33), 6)
		L.call(Vector2(-4, -13), Vector2(8, -22), 5); L.call(Vector2(8, -21), Vector2(15, -35), 6); draw_circle(o + Vector2(-9, -25), 7, PAPER, true, -1, true)
		draw_arc(o + Vector2(48, 16), 40, PI * 1.06, PI * 1.40, 12, Color(PAPER, 0.55), 2.5, true); draw_circle(o + Vector2(38, -26), 5, PAPER, true, -1, true)
	else:
		L.call(Vector2(-3, -10), Vector2(-10, 9), 12); L.call(Vector2(-10, 10), Vector2(-26, 32), 7); L.call(Vector2(-9, 10), Vector2(9, 15), 7); L.call(Vector2(9, 15), Vector2(10, 33), 6)
		L.call(Vector2(-1, -11), Vector2(13, 2), 5); L.call(Vector2(13, 2), Vector2(24, 25), 6.5); draw_circle(o + Vector2(0, -25), 7, PAPER, true, -1, true)
		draw_circle(o + Vector2(35, 28), 4.5, PAPER, true, -1, true)

func _map() -> void:                                          # small field plan, turned the way the camera looks
	var c := Vector2(136 + _pads.x, 292 + _pads.y); var k := 84.0 / Ground.RZ
	draw_set_transform(c, 0, Vector2(Ground.RX / Ground.RZ, 1)); draw_circle(Vector2.ZERO, 91, EDGE, true, -1, true); draw_circle(Vector2.ZERO, 89, Color(GLASS, 0.9), true, -1, true); draw_arc(Vector2.ZERO, 82, 0, TAU, 60, Color(PAPER, 0.25), 2, true); draw_set_transform(Vector2.ZERO)
	var flip: float = m.map_flip()
	draw_rect(Rect2(c - Vector2(2.5, 13), Vector2(5, 26)), Color(PAPER, 0.5))
	draw_circle(c + Vector2(m.bowler.position.x, m.bowler.position.z).limit_length(60) * k * flip, 3.6, PAPER, true, -1, true)
	for p: Player in m.fielders.values(): draw_circle(c + Vector2(p.position.x, p.position.z) * k * flip, 3.6, PAPER, true, -1, true)
	draw_circle(c + Vector2(m.striker.position.x, m.striker.position.z) * k * flip, 4.5, LIME, true, -1, true)
	if m.ball_node.visible: draw_circle(c + (Vector2(m.ball_node.position.x, m.ball_node.position.z) * k * flip).limit_length(98), 6, AMBER, true, -1, true)

func _banner() -> void:                                      # across the top in play; low on the left when a player fills the picture
	var a := minf(1.0, banner_t * 4.0); var close: bool = m.cut != "" and (m.cut == "intro" or m.cut_t >= 0.0)
	var w := maxf(bold.get_string_size(banner, HORIZONTAL_ALIGNMENT_LEFT, -1, 76).x, semi.get_string_size(banner_sub, HORIZONTAL_ALIGNMENT_LEFT, -1, 30).x) + 84; var h := 126.0 if banner_sub != "" else 92.0
	var x := _pads.x + 38.0 if close else size.x / 2 - w / 2; var y := size.y - 170.0 - _pads.w if close else 118.0 + _pads.y; var k := 26.0
	draw_colored_polygon([Vector2(x + k, y), Vector2(x + w + k, y), Vector2(x + w, y + h), Vector2(x, y + h)], Color(0.05, 0.065, 0.07, 0.90 * a))
	draw_colored_polygon([Vector2(x + k, y), Vector2(x + k + 14, y), Vector2(x + 14, y + h), Vector2(x, y + h)], Color(banner_c, a))
	_txt(bold, Vector2(x + w / 2 + 20, y + 76), banner, 76, Color(banner_c, a), 1)
	if banner_sub != "": _txt(semi, Vector2(x + w / 2 + 14, y + 110), banner_sub, 30, Color(PAPER, a), 1)

func _label(t: String, f: Font, s: int, c: Color) -> Label:
	var l := Label.new(); l.text = t; l.add_theme_font_override("font", f); l.add_theme_font_size_override("font_size", s); l.add_theme_color_override("font_color", c); return l

func _button(t: String, big := false) -> Button:
	var b := Button.new(); b.text = t; b.focus_mode = Control.FOCUS_NONE
	b.add_theme_font_override("font", bold if big else semi); b.add_theme_font_size_override("font_size", 54 if big else 32)
	for st in ["normal", "hover", "pressed"]:
		var s := StyleBoxFlat.new(); s.set_corner_radius_all(16); s.content_margin_left = 30; s.content_margin_right = 30; s.content_margin_top = 10; s.content_margin_bottom = 12
		s.bg_color = (GOLD if big else Color(CREAM, 0.14)) if st != "pressed" else (GOLD.darkened(0.15) if big else Color(CREAM, 0.3)); b.add_theme_stylebox_override(st, s)
	for st in ["font_color", "font_hover_color", "font_pressed_color"]: b.add_theme_color_override(st, INK if big else CREAM)
	b.pressed.connect(func(): m.sfx.hit("tick", -6.0)); return b


func _box(vertical := true, gap := 14) -> BoxContainer:
	var b: BoxContainer = VBoxContainer.new() if vertical else HBoxContainer.new(); b.add_theme_constant_override("separation", gap); return b

func _pic(path: String, w: float, h: float) -> TextureRect:
	var r := TextureRect.new(); r.texture = load(path); r.expand_mode = TextureRect.EXPAND_IGNORE_SIZE; r.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED; r.custom_minimum_size = Vector2(w, h); r.mouse_filter = Control.MOUSE_FILTER_IGNORE; return r

func _shade(from: Color, to: Color, r: Rect2, down := false) -> void:      # a soft wash behind text; r in fractions of the screen
	var g := Gradient.new(); g.colors = [from, to]; var t := GradientTexture2D.new(); t.gradient = g; t.width = 64; t.height = 64
	if down: t.fill_to = Vector2(0, 1)
	var x := TextureRect.new(); x.texture = t; x.expand_mode = TextureRect.EXPAND_IGNORE_SIZE; x.mouse_filter = Control.MOUSE_FILTER_IGNORE; _root.add_child(x)
	x.anchor_left = r.position.x; x.anchor_top = r.position.y; x.anchor_right = r.end.x; x.anchor_bottom = r.end.y

func open(name: String) -> void:
	if _root: _root.queue_free()
	screen = name; playing = name == "play"; stick = Vector2.ZERO; _stick_id = -1; _swipe_id = -1; banner_t = 0.0; timing_t = 0.0; chip_t = 0.0; hint = ""; loft = false
	_root = Control.new(); _root.set_anchors_preset(Control.PRESET_FULL_RECT); _root.mouse_filter = Control.MOUSE_FILTER_IGNORE if playing else Control.MOUSE_FILTER_STOP; _root.show_behind_parent = name == "how"; add_child(_root)
	match name:
		"title": _title()
		"settings": _settings()
		"play": _play_buttons()

func _put(c: Control, preset: int, off := Vector2.ZERO) -> void:
	_root.add_child(c); c.set_anchors_and_offsets_preset(preset, Control.PRESET_MODE_MINSIZE)
	if preset in [Control.PRESET_CENTER, Control.PRESET_CENTER_BOTTOM, Control.PRESET_CENTER_TOP]: c.grow_horizontal = Control.GROW_DIRECTION_BOTH
	if preset in [Control.PRESET_CENTER, Control.PRESET_CENTER_LEFT, Control.PRESET_CENTER_RIGHT]: c.grow_vertical = Control.GROW_DIRECTION_BOTH
	if preset in [Control.PRESET_BOTTOM_RIGHT, Control.PRESET_CENTER_RIGHT, Control.PRESET_TOP_RIGHT]: c.grow_horizontal = Control.GROW_DIRECTION_BEGIN
	if preset in [Control.PRESET_BOTTOM_LEFT, Control.PRESET_BOTTOM_RIGHT, Control.PRESET_CENTER_BOTTOM]: c.grow_vertical = Control.GROW_DIRECTION_BEGIN
	c.offset_left += off.x; c.offset_right += off.x; c.offset_top += off.y; c.offset_bottom += off.y

func _logo(s: int) -> Control:
	var h := _box(false, int(s * 0.14)); h.mouse_filter = Control.MOUSE_FILTER_IGNORE
	for w in [["OVER", CREAM], ["&", GOLD], ["OUT", CREAM]]:
		var l := _label(w[0], bold, s, w[1]); l.add_theme_color_override("font_shadow_color", Color(INK, 0.7)); l.add_theme_constant_override("shadow_offset_y", int(s * 0.05)); l.add_theme_constant_override("shadow_offset_x", 0); h.add_child(l)
	return h

func _title() -> void:                                       # one tap to the first ball
	_shade(Color(0.02, 0.03, 0.04, 0.88), Color(0.02, 0.03, 0.04, 0.0), Rect2(0, 0, 0.66, 1), false)
	var v := _box(true, 20); v.add_child(_logo(140)); v.add_child(_label("Six balls. One chase.", semi, 38, Color(PAPER, 0.9)))
	var go := _button("PLAY THE OVER", true); go.custom_minimum_size = Vector2(440, 100); go.pressed.connect(func(): m.sfx.hit("bat_sweet", -6.0); m.mode = "bat"; m.start()); v.add_child(go)
	var h := _box(false, 16); v.add_child(h)
	for o in [["Practice", func(): m.mode = "nets"; m.start()], ["Settings", func(): m.front("settings")]]:
		var b := _button(o[0]); b.custom_minimum_size = Vector2(212, 78); b.pressed.connect(o[1]); h.add_child(b)
	go.size_flags_horizontal = Control.SIZE_SHRINK_BEGIN; _put(v, Control.PRESET_CENTER_LEFT, Vector2(80 + _pads.x, 0))

func _back(to := "title") -> void:
	var b := _button("Back"); b.pressed.connect(func(): m.front(to)); _put(b, Control.PRESET_TOP_LEFT, Vector2(36 + _pads.x, 28))

func _settings() -> void:
	_shade(Color(INK, 0.72), Color(INK, 0.30), Rect2(0, 0, 1, 1), true); _back()
	var v := _box(true, 16); v.custom_minimum_size.x = 760; v.add_child(_label("SETTINGS", bold, 72, GOLD))
	for o in [["pace", "Difficulty", PACES], ["you", "Your side", ["Herons", "Kites", "Otters", "Embers"]], ["sound", "Sound", ["On", "Off"]]]:
		var b := _button(""); b.alignment = HORIZONTAL_ALIGNMENT_LEFT; v.add_child(b); b.custom_minimum_size.y = 76
		var say := func(): b.text = "%s:   %s" % [o[1], o[2][m.opts[o[0]] % o[2].size()]]
		b.pressed.connect(func(): m.opts[o[0]] = (m.opts[o[0]] + 1) % o[2].size(); m.opts["opp"] = (m.opts["you"] + 1) % 4; say.call(); option_changed.emit()); say.call()
	var r := _button(""); r.alignment = HORIZONTAL_ALIGNMENT_LEFT; r.custom_minimum_size.y = 76; v.add_child(r)
	var tell := func(): r.text = "Timing shift:   none" if m.opts["lag"] == 0 else "Timing shift:   %d ms   (tap to clear)" % m.opts["lag"]
	r.pressed.connect(func(): m.opts["lag"] = 0; tell.call(); option_changed.emit()); tell.call()
	for b in v.get_children():
		if b is Button: (b.get_theme_stylebox("normal") as StyleBoxFlat).bg_color = Color(INK, 0.86); (b.get_theme_stylebox("hover") as StyleBoxFlat).bg_color = Color(INK, 0.86)
	_put(v, Control.PRESET_CENTER, Vector2(0, 0))

func _play_buttons() -> void:
	var q := _button(""); q.custom_minimum_size = Vector2(72, 68); q.accessibility_name = "Pause"
	for st in ["normal", "hover", "pressed"]: var g := q.get_theme_stylebox(st) as StyleBoxFlat; g.bg_color = GLASS if st != "pressed" else Color(0.2, 0.24, 0.25, 0.9); g.set_border_width_all(2); g.border_color = EDGE
	var bars := Control.new(); bars.mouse_filter = Control.MOUSE_FILTER_IGNORE; q.add_child(bars); bars.draw.connect(func(): bars.draw_rect(Rect2(23, 18, 9, 32), PAPER); bars.draw_rect(Rect2(40, 18, 9, 32), PAPER))
	q.pressed.connect(pause); _put(q, Control.PRESET_TOP_RIGHT, Vector2(-38 - _pads.z, 24 + _pads.y))
	if m.mode == "nets":
		var names := ["Any length", "Full", "Good length", "Short"]; var h := _box(false, 10); var b := _button("Balls:  " + names[m.net_len]); h.add_child(b)
		b.pressed.connect(func(): m.net_len = (m.net_len + 1) % 4; b.text = "Balls:  " + names[m.net_len])
		var f := _button("Suit my timing"); h.add_child(f); f.pressed.connect(func(): m.suit_timing())
		for c: Button in h.get_children():
			c.add_theme_font_size_override("font_size", 27)
			for st in ["normal", "hover"]: (c.get_theme_stylebox(st) as StyleBoxFlat).bg_color = GLASS
		_put(h, Control.PRESET_TOP_RIGHT, Vector2(-126 - _pads.z, 28 + _pads.y))

func pause() -> void:
	if not playing or _sheet: return
	get_tree().paused = true; _sheet = PanelContainer.new(); _sheet.process_mode = Node.PROCESS_MODE_ALWAYS
	var s := StyleBoxFlat.new(); s.bg_color = Color(GLASS, 0.95); s.set_corner_radius_all(24); s.set_content_margin_all(34); s.set_border_width_all(2); s.border_color = EDGE; _sheet.add_theme_stylebox_override("panel", s)
	var v := _box(true, 16); v.custom_minimum_size.x = 380; _sheet.add_child(v); v.add_child(_label("PAUSED", bold, 64, PAPER))
	for o in [["RESUME", true, func(): pass], ["Start again", false, func(): m.start()], ["Leave", false, func(): m.front("title")]]:
		var b := _button(o[0], o[1]); b.pressed.connect(func(): get_tree().paused = false; _sheet.queue_free(); _sheet = null; (o[2] as Callable).call()); v.add_child(b)
	_put(_sheet, Control.PRESET_CENTER)

# ------------------------------------------------------------------ cards
func _card(w: float) -> VBoxContainer:
	open("card"); var p := PanelContainer.new(); var s := StyleBoxFlat.new(); s.bg_color = Color(INK, 0.90); s.set_corner_radius_all(26); s.set_content_margin_all(38); p.add_theme_stylebox_override("panel", s)
	p.custom_minimum_size.x = w; var v := _box(); p.add_child(v); _put(p, Control.PRESET_CENTER_LEFT, Vector2(80 + _pads.x, 0)); return v

func show_result(won: bool, tie: bool) -> void:
	var v := _card(780); var gap: int = m.target - 1 - m.runs; var head := "ALL SQUARE" if tie else ("WON IT!" if won else ("SO CLOSE" if absi(gap) <= 3 else "NOT THIS TIME"))
	v.add_child(_label(head, bold, 96, GOLD if won or tie else CORAL))
	var bat: String = Player.TEAM[m.bat_team()]["name"].capitalize()
	var how := "%s finished %d for %d chasing %d" % [bat, m.runs, m.wickets, m.target]
	v.add_child(_label(how, semi, 38, CREAM))
	if won and not m.user_bats and gap > 0: v.add_child(_label("Defended with %d to spare" % gap, semi, 32, MINT))
	elif won and m.user_bats and m.balls < 6: v.add_child(_label("Home with %d %s left" % [6 - m.balls, "ball" if m.balls == 5 else "balls"], semi, 32, MINT))
	var over := _box(false, 10); v.add_child(over)
	for s: String in m.log:
		var p := PanelContainer.new(); var sb := StyleBoxFlat.new(); sb.set_corner_radius_all(26); sb.bg_color = CORAL if s == "W" else (GOLD if s in ["4", "6"] else CREAM); p.add_theme_stylebox_override("panel", sb); p.custom_minimum_size = Vector2(52, 52)
		var l := _label(s, bold, 30, INK); l.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER; l.vertical_alignment = VERTICAL_ALIGNMENT_CENTER; p.add_child(l); over.add_child(p)
	var sv: Dictionary = m.save
	v.add_child(_label("Won %d of %d     Streak %d     Best streak %d" % [sv["won"], sv["played"], sv["streak"], sv["best_streak"]], semi, 28, Color(CREAM, 0.75)))
	var h := _box(false, 16); v.add_child(h)
	var again := _button("AGAIN", true); again.custom_minimum_size.x = 240; h.add_child(again); again.pressed.connect(func(): m.start())
	var menu := _button("Menu"); h.add_child(menu); menu.pressed.connect(func(): m.front("title"))
