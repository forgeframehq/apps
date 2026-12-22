class_name Hud
extends Control
## Everything on the glass: score strip, thumb controls, timing, field map, and every screen before and after a match.

signal swiped(dir: Vector2, tap: bool)       # screen direction, y down
signal option_changed

const INK := Color("0b1f2e"); const CREAM := Color("fff4dc"); const GOLD := Color("ffc428"); const CORAL := Color("e4572e"); const TEAL := Color("1c7fa8"); const MINT := Color("59dd7a")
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
var _pads := Vector4.ZERO
var _ctl := 0.0; var _bowl := 0.0; var _clock := 0.0
var _lesson := 0

func _ready() -> void:
	mouse_filter = Control.MOUSE_FILTER_IGNORE; _fit(); get_viewport().size_changed.connect(_fit)

func _fit() -> void: position = Vector2.ZERO; size = get_viewport_rect().size

func _insets() -> void:                       # keep clear of camera cut-outs
	var win := Vector2(DisplayServer.window_get_size()); var safe := DisplayServer.get_display_safe_area()
	if win.x < 1.0 or safe.size.x <= 0 or OS.get_name() != "Android": return
	var k := size.x / win.x
	_pads = Vector4(clampf(safe.position.x * k, 0, 120), clampf(safe.position.y * k, 0, 60), clampf((win.x - safe.end.x) * k, 0, 120), clampf((win.y - safe.end.y) * k, 0, 60))

# ------------------------------------------------------------------ touch
func stick_home() -> Vector2: return Vector2(170 + _pads.x, size.y - 165 - _pads.w)
func loft_home() -> Vector2: return Vector2(size.x - 130 - _pads.z, size.y - 125 - _pads.w)
func bowl_home() -> Vector2: return Vector2(size.x - 150 - _pads.z, size.y - 150 - _pads.w)
func pill(i: int) -> Rect2: return Rect2(size.x * 0.5 - 420 + i * 158, size.y - 92 - _pads.w, 150, 68)
func field_pill() -> Rect2: return Rect2(size.x - 322 - _pads.z, 210 + _pads.y, 300, 56)

func _unhandled_input(e: InputEvent) -> void:
	if not playing: return
	if e is InputEventScreenTouch:
		if e.pressed:
			if m.cut == "intro" and m.cut_t > 0.4: m.cut_t = 2.6
			if m.bowl_touch() and _bowl_press(e.position): return
			if m.user_bats and e.position.distance_to(loft_home()) < 82:
				loft = not loft; m.sfx.hit("tick", -6.0, 1.2 if loft else 0.9); return
			if e.position.x < size.x * 0.40 and _stick_id < 0:
				_stick_id = e.index
				_stick_at = stick_home() if e.position.distance_to(stick_home()) < 150 else e.position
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

func _bowl_press(p: Vector2) -> bool:
	if m.state == m.READY:
		for i in 5:
			if pill(i).grow(6).has_point(p): m.ball_kind = Rules.BALLS.keys()[i]; m.sfx.hit("tick", -6.0, 1.1); return true
		if field_pill().grow(8).has_point(p):
			var f := Rules.FIELDS.keys(); m.set_field(f[(f.find(m.field_name) + 1) % f.size()]); m.sfx.hit("tick", -6.0); return true
		if p.distance_to(bowl_home()) < 112: m.press_bowl(); m.sfx.hit("tick", -4.0, 0.8); return true
		return false
	if p.x > size.x * 0.40: m.press_release(); return true
	return false

func _drag_stick(p: Vector2) -> void: stick = ((p - _stick_at) / 78.0).limit_length(1.0)

# ------------------------------------------------------------------ messages
func shout(t: String, sub := "", c := GOLD, secs := 1.8) -> void: banner = t; banner_sub = sub; banner_c = c; banner_t = secs
func show_timing(word: String, e: float) -> void: timing_word = word; timing = clampf(e, -1.4, 1.4); timing_t = 1.7
func show_chip(t: String, secs := 2.2) -> void: chip = t; chip_t = secs

func _process(dt: float) -> void:
	var real := dt / maxf(Engine.time_scale, 0.01)
	banner_t -= real; timing_t -= real; chip_t -= real; _clock += real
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
	if screen == "how": _swipe_plan(); return
	if not playing: return
	var intro: bool = m.cut == "intro"
	if not intro: _score()
	_ctl = move_toward(_ctl, 1.0 if m.wants_touch() and not intro else 0.0, 0.10); _bowl = move_toward(_bowl, 1.0 if m.bowl_touch() and not intro else 0.0, 0.10)
	if _ctl > 0.02: draw_set_transform(Vector2(0, (1.0 - _ctl) * 260.0)); _joystick("MOVE"); _loft(); draw_set_transform(Vector2.ZERO)
	if _bowl > 0.02: draw_set_transform(Vector2(0, (1.0 - _bowl) * 260.0)); _bowling(); draw_set_transform(Vector2.ZERO)
	if not intro: _map()
	_closing()
	if timing_t > 0.0 and banner_t <= 0.0: _timing(minf(1.0, timing_t * 4.0))
	if chip_t > 0.0 and not intro:
		var w := semi.get_string_size(chip, HORIZONTAL_ALIGNMENT_LEFT, -1, 30).x + 44; var a := minf(1.0, chip_t * 3.0)
		_plate(Rect2(24 + _pads.x, 104 + _pads.y, w, 46), Color(INK, 0.82 * a), 10); _txt(semi, Vector2(46 + _pads.x, 137 + _pads.y), chip, 30, Color(CREAM, a))
	if banner_t > 0.0: _banner()
	if hint != "" and banner_t <= 0.0:
		var w := semi.get_string_size(hint, HORIZONTAL_ALIGNMENT_LEFT, -1, 32).x + 56
		_plate(Rect2(size.x / 2 - w / 2, 112 + _pads.y, w, 54), Color(INK, 0.80), 14); _txt(semi, Vector2(size.x / 2, 150 + _pads.y), hint, 32, CREAM, 1)

func _score() -> void:
	var x := 24.0 + _pads.x; var y := 20.0 + _pads.y; var team: Dictionary = Player.TEAM[m.bat_team()]
	_plate(Rect2(x, y, 716, 70), Color(INK, 0.90), 14); _plate(Rect2(x, y, 14, 70), team["c"][0].lightened(0.15), 6)
	if m.mode == "nets":
		_txt(bold, Vector2(x + 34, y + 49), "PRACTICE", 40, GOLD)
		var s := 0.0
		for e: float in m.errs: s += e
		var ms := int(s / maxi(1, m.errs.size()) * 1000.0)
		_txt(semi, Vector2(x + 210, y + 46), "Swipe as the ring closes" if m.errs.is_empty() else ("Lately: right on time" if absi(ms) < 15 else "Lately: %d ms %s" % [absi(ms), "early" if ms < 0 else "late"]), 32, CREAM); return
	_txt(semi, Vector2(x + 32, y + 47), team["name"], 34, CREAM)
	_txt(bold, Vector2(x + 146, y + 53), "%d/%d" % [m.runs, m.wickets], 52, GOLD)
	for i in 6 + m.extras:                                   # this over, ball by ball
		if i > 8: break
		var step := 44.0 if m.extras == 0 else 264.0 / (6 + mini(m.extras, 3))
		var c := Vector2(x + 276 + i * step, y + 35)
		if i < m.log.size():
			var s: String = m.log[i]
			var col: Color = CORAL if s == "W" else (GOLD if s in ["4", "6"] else CREAM)
			draw_circle(c, 17, col, true, -1, true); _txt(bold, c + Vector2(0, 9), s, 25 if s.length() < 2 else 20, INK, 1)
		else: draw_arc(c, 15, 0, TAU, 28, Color(CREAM, 0.45), 2.5, true)
	var need: int = maxi(0, m.target - m.runs); var left: int = 6 - m.balls
	_txt(semi, Vector2(x + 620, y + 30), "BALLS LEFT" if m.target == 0 else ("NEED" if m.user_bats else "THEY NEED"), 22, Color(CREAM, 0.75), 1)
	_txt(bold, Vector2(x + 620, y + 60), str(left) if m.target == 0 else ("%d off %d" % [need, left] if need > 0 else "DONE"), 32, CREAM, 1)

func _joystick(word: String) -> void:
	var c := _stick_at if _stick_id >= 0 else stick_home()
	draw_circle(c, 92, Color(INK, 0.34), true, -1, true); draw_arc(c, 92, 0, TAU, 48, Color(CREAM, 0.55), 3, true)
	for a in 4:
		var d := Vector2.RIGHT.rotated(a * PI / 2); var p := c + d * 74; var n := d.orthogonal()
		draw_colored_polygon([p + d * 9, p + n * 9, p - n * 9], Color(CREAM, 0.6))
	draw_circle(c + stick * 56, 38, Color(CREAM, 0.90), true, -1, true); draw_arc(c + stick * 56, 38, 0, TAU, 32, Color(INK, 0.4), 2, true)
	if m.user_bats and m.state in [m.RUNUP, m.FLIGHT]:       # what forward and back mean once the ball is coming
		var f: float = m.map_flip()
		_txt(semi, c + Vector2(0, 122 if f > 0 else -104), "FRONT FOOT", 22, Color(CREAM, 0.9), 1); _txt(semi, c + Vector2(0, -104 if f > 0 else 122), "BACK FOOT", 22, Color(CREAM, 0.9), 1)
	else: _txt(semi, c + Vector2(0, 122), word, 24, Color(CREAM, 0.85), 1)

func _loft() -> void:
	var l := loft_home()
	draw_circle(l, 66, Color(GOLD, 0.95) if loft else Color(INK, 0.55), true, -1, true); draw_arc(l, 66, 0, TAU, 44, GOLD if not loft else CREAM, 4, true)
	var ic := INK if loft else CREAM
	draw_arc(l + Vector2(0, 14), 30, PI * 1.08, PI * 1.86, 18, ic, 5, true); draw_colored_polygon([l + Vector2(38, 12), l + Vector2(16, 0), l + Vector2(34, -14)], ic)
	_txt(bold, l + Vector2(0, 38), "LOFT", 26, ic, 1); _txt(semi, l + Vector2(0, 92), "IN THE AIR" if loft else "ALONG THE GROUND", 22, Color(CREAM, 0.85), 1)
	if trace.size() > 1 and (trace_t > 0.0 or _swipe_id >= 0):
		for i in range(1, trace.size()): draw_line(trace[i - 1], trace[i], Color(GOLD, 0.85 * float(i) / trace.size()), 3.0 + 9.0 * i / trace.size(), true)

func _bowling() -> void:
	var ready: bool = m.state == m.READY
	if not m.leapt: _joystick("AIM")
	var b := bowl_home()
	if ready:
		var c := Vector2(size.x * 0.5 - 24, size.y - 112 - _pads.w)
		var line: String = "wide of off" if m.aim.x < -0.45 else ("off stump" if m.aim.x < -0.08 else ("middle" if m.aim.x < 0.08 else ("leg stump" if m.aim.x < 0.25 else "down leg")))
		_plate(Rect2(c.x - 396, c.y - 32, 790, 44), Color(INK, 0.62), 12)
		_txt(semi, c, "%s, %s     %s" % [Rules.length_name(m.aim.y), line, BALL_TIPS[m.ball_kind]], 28, CREAM, 1)
		for i in 5:
			var k: String = Rules.BALLS.keys()[i]; var on: bool = k == m.ball_kind; var r := pill(i)
			_plate(r, Color(GOLD, 0.96) if on else Color(INK, 0.72), 16); _txt(bold, r.position + Vector2(r.size.x / 2, 28), k, 25, INK if on else CREAM, 1)
			var pts := PackedVector2Array(); var bend: float = {"OUTSWING": -1.0, "INSWING": 1.0}.get(k, 0.0)      # a little drawing of its path
			for j in 13:
				var u := j / 12.0; var x := bend * u * u * 8.0 + (0.0 if k != "CUTTER" or u < 0.6 else -(u - 0.6) * 24.0)
				pts.append(r.position + Vector2(26 + u * (98 if k != "SLOWER" else 62), 47 + x + (sin(u * PI * 3.0) * 4.0 if k == "SLOWER" else 0.0)))
			draw_polyline(pts, INK if on else GOLD, 4.0, true)
		var fr := field_pill(); _plate(fr, Color(INK, 0.80), 14); _txt(semi, fr.position + Vector2(18, 38), "FIELD", 24, Color(CREAM, 0.7)); _txt(bold, fr.position + Vector2(fr.size.x - 18, 39), m.field_name.to_upper(), 28, GOLD, 2)
		draw_circle(b, 96, Color(GOLD, 0.96), true, -1, true); draw_arc(b, 96, 0, TAU, 56, CREAM, 5, true); _txt(bold, b + Vector2(0, 17), "BOWL", 50, INK, 1)
	elif m.tap_err == INF:
		var hot: bool = m.leapt and absf(m.tap_in()) < 0.06
		draw_circle(b, 96, Color(MINT if hot else CREAM, 0.95 if m.leapt else 0.35), true, -1, true); _txt(bold, b + Vector2(0, 15), "RELEASE", 42, INK, 1)

## The closing ring, the same idea with bat or ball: act when it meets the inner one.
func _closing() -> void:
	var at := Vector2.ZERO; var u := 9.0; var span := 0.5; var a := 1.0
	if m.bowl_touch() and m.state == m.RUNUP and m.tap_err == INF:
		at = m.cam.unproject_position(m.ring.position); u = m.tap_in(); span = 0.75
	elif m.user_bats and m.state in [m.RUNUP, m.FLIGHT] and not m.played:
		a = 1.0 if m.mode == "nets" else [1.0, 0.8, 0.0][m.opts["pace"]]
		if a <= 0.0 or m.path.is_empty(): return
		var z: float = m.striker.position.z + 0.55
		at = m.cam.unproject_position(Ball.at(m.path, Ball.time_at_z(m.path, z))); u = m.swipe_in() + m.opts["lag"] * 0.001
	if u > span or u < -0.14: return
	var c := MINT if absf(u) < 0.045 else (CREAM if u > 0 else CORAL)
	draw_arc(at, 30, 0, TAU, 40, Color(c, 0.95 * a), 5, true); draw_arc(at, 30 + maxf(0.0, u) / span * 150.0, 0, TAU, 64, Color(c, a * clampf((span - u) * 8.0, 0.0, 0.9)), 6, true)

func _map() -> void:                                          # small field plan, turned the way the camera looks
	var c := Vector2(size.x - 108 - _pads.z, 112 + _pads.y); var k := 84.0 / Ground.RZ
	draw_set_transform(c, 0, Vector2(Ground.RX / Ground.RZ, 1)); draw_circle(Vector2.ZERO, 90, Color(INK, 0.62), true, -1, true); draw_circle(Vector2.ZERO, 84, Color(0.16, 0.42, 0.16, 0.85), true, -1, true); draw_set_transform(Vector2.ZERO)
	var flip: float = m.map_flip()
	draw_rect(Rect2(c - Vector2(2.5, 13), Vector2(5, 26)), Color("d8bd86"))
	draw_circle(c + Vector2(m.bowler.position.x, m.bowler.position.z).limit_length(60) * k * flip, 4.5, CORAL, true, -1, true)
	for p: Player in m.fielders.values(): draw_circle(c + Vector2(p.position.x, p.position.z) * k * flip, 4.5, CORAL, true, -1, true)
	draw_circle(c + Vector2(m.striker.position.x, m.striker.position.z) * k * flip, 5, GOLD, true, -1, true)
	if m.ball_node.visible: draw_circle(c + (Vector2(m.ball_node.position.x, m.ball_node.position.z) * k * flip).limit_length(98), 3.5, Color.WHITE, true, -1, true)

func _timing(a: float) -> void:
	var c := Vector2(size.x * 0.73, 286 + _pads.y); var w := 170.0
	_plate(Rect2(c - Vector2(w + 20, 58), Vector2(w * 2 + 40, 92)), Color(INK, 0.80 * a), 14)
	draw_rect(Rect2(c + Vector2(-w, 4), Vector2(w * 2, 12)), Color(CORAL, a)); draw_rect(Rect2(c + Vector2(-w * 0.71, 4), Vector2(w * 1.42, 12)), Color(GOLD, a)); draw_rect(Rect2(c + Vector2(-w * 0.19, 4), Vector2(w * 0.38, 12)), Color(0.35, 0.85, 0.45, a))
	var x := c.x + timing / 1.4 * w; draw_colored_polygon([Vector2(x, c.y + 1), Vector2(x - 10, c.y - 13), Vector2(x + 10, c.y - 13)], Color(CREAM, a)); draw_rect(Rect2(x - 2, c.y, 4, 20), Color(CREAM, a))
	_txt(bold, c + Vector2(0, -22), timing_word, 34, Color(CREAM, a), 1); _txt(semi, c + Vector2(-w, -22), "EARLY", 20, Color(CREAM, 0.6 * a)); _txt(semi, c + Vector2(w, -22), "LATE", 20, Color(CREAM, 0.6 * a), 2)

func _banner() -> void:                                      # across the top in play; low on the left when a player fills the picture
	var a := minf(1.0, banner_t * 4.0); var close: bool = m.cut != "" and (m.cut == "intro" or m.cut_t >= 0.0); var h := 128.0 if banner_sub != "" else 100.0
	var w := maxf(bold.get_string_size(banner, HORIZONTAL_ALIGNMENT_LEFT, -1, 84).x, semi.get_string_size(banner_sub, HORIZONTAL_ALIGNMENT_LEFT, -1, 32).x) + 96
	var x := _pads.x + 24.0 if close else size.x / 2 - w / 2; var y := size.y * 0.84 if close else size.y * 0.27
	draw_colored_polygon([Vector2(x + 24, y - 78), Vector2(x + w + 24, y - 78), Vector2(x + w, y - 78 + h), Vector2(x, y - 78 + h)], Color(INK, 0.86 * a))
	draw_colored_polygon([Vector2(x + 24, y - 78), Vector2(x + 38, y - 78), Vector2(x + 14, y - 78 + h), Vector2(x, y - 78 + h)], Color(banner_c, a))
	_txt(bold, Vector2(x + w / 2 + 14, y + 6), banner, 84, Color(banner_c, a), 1)
	if banner_sub != "": _txt(semi, Vector2(x + w / 2 + 8, y + 40), banner_sub, 32, Color(CREAM, a), 1)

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
		"menu": _menu()
		"teams": _teams()
		"how": _how()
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

func _title() -> void:                                       # one tap to the first ball; everything else is behind the second button
	_shade(Color(INK, 0.80), Color(INK, 0.0), Rect2(0, 0, 0.62, 1), false)
	var p := _pic("res://art/title.png", 860, 720); _put(p, Control.PRESET_BOTTOM_RIGHT, Vector2(-_pads.z, 0))
	var v := _box(true, 22); v.add_child(_logo(150)); v.add_child(_label("Six balls. One chase.", semi, 38, Color(CREAM, 0.9)))
	var go := _button("PLAY THE OVER", true); go.custom_minimum_size = Vector2(440, 96); go.pressed.connect(func(): m.sfx.hit("bat_sweet", -6.0); m.mode = "bat"; m.start()); v.add_child(go)
	var more := _button("Bowl, full match, practice"); more.custom_minimum_size = Vector2(440, 78); more.pressed.connect(func(): m.front("menu")); v.add_child(more)
	for b: Control in [go, more]: b.size_flags_horizontal = Control.SIZE_SHRINK_BEGIN
	_put(v, Control.PRESET_CENTER_LEFT, Vector2(80 + _pads.x, 0))

func _tile(t: String, sub: String, art: String, go: Callable) -> Button:
	var b := Button.new(); b.focus_mode = Control.FOCUS_NONE; b.custom_minimum_size = Vector2(440, 400); b.clip_contents = true
	for st in ["normal", "hover", "pressed"]:
		var s := StyleBoxFlat.new(); s.set_corner_radius_all(28); s.bg_color = Color(INK, 0.86) if st != "pressed" else Color(TEAL, 0.95); s.border_width_bottom = 10; s.border_color = GOLD; b.add_theme_stylebox_override(st, s)
	var p := _pic(art, 400, 236); p.position = Vector2(20, 16); b.add_child(p)
	var l := _label(t, bold, 58, GOLD); l.position = Vector2(30, 254); b.add_child(l); var l2 := _label(sub, semi, 29, CREAM); l2.position = Vector2(30, 328); b.add_child(l2)
	b.pressed.connect(func(): m.sfx.hit("tick", -4.0); go.call()); return b

func _pick(mode: String) -> void: m.front("teams", {"mode": mode})

func _menu() -> void:
	_shade(Color(INK, 0.72), Color(INK, 0.30), Rect2(0, 0, 1, 1), true)
	_put(_logo(76), Control.PRESET_TOP_LEFT, Vector2(70 + _pads.x, 26))
	var row := _box(false, 26)
	row.add_child(_tile("BAT AN OVER", "Chase the target in six balls", "res://art/tile_bat.png", _pick.bind("bat")))
	row.add_child(_tile("BOWL AN OVER", "Six balls to defend your score", "res://art/tile_ball.png", _pick.bind("bowl")))
	var col := _box(true, 16); row.add_child(col)
	for o in [["FULL MATCH", "One over each, toss for it", func(): _pick("full")], ["PRACTICE", "Find your timing", func(): m.mode = "nets"; m.start()], ["HOW TO PLAY", "Every shot, shown to you", func(): m.front("how")], ["SETTINGS", "Speed, camera, sound", func(): m.front("settings")]]:
		var b := _button(""); b.custom_minimum_size = Vector2(410, 88); col.add_child(b)
		var v := _box(true, -6); v.position = Vector2(24, 8); v.mouse_filter = Control.MOUSE_FILTER_IGNORE; b.add_child(v)
		v.add_child(_label(o[0], bold, 38, CREAM)); v.add_child(_label(o[1], semi, 24, Color(CREAM, 0.72))); b.pressed.connect(o[2])
		for st in ["normal", "hover"]: (b.get_theme_stylebox(st) as StyleBoxFlat).bg_color = Color(INK, 0.86)
	_put(row, Control.PRESET_CENTER, Vector2(0, 34))
	var sv: Dictionary = m.save
	if sv["played"] > 0: _put(_label("Won %d of %d     Best streak %d     Sixes hit %d     Wickets taken %d" % [sv["won"], sv["played"], sv["best_streak"], sv["sixes"], sv["wickets"]], semi, 27, Color(CREAM, 0.85)), Control.PRESET_CENTER_BOTTOM, Vector2(0, -20))

func _back(to := "menu") -> void:
	var b := _button("Back"); b.pressed.connect(func(): m.front(to)); _put(b, Control.PRESET_TOP_LEFT, Vector2(36 + _pads.x, 28))

func _teams() -> void:
	_shade(Color(INK, 0.80), Color(INK, 0.0), Rect2(0, 0, 1, 0.3), true); _shade(Color(INK, 0.0), Color(INK, 0.85), Rect2(0, 0.62, 1, 0.38), true)
	_back(); _put(_label({"bat": "BAT AN OVER", "bowl": "BOWL AN OVER", "full": "FULL MATCH"}.get(m.mode, ""), bold, 60, GOLD), Control.PRESET_CENTER_TOP, Vector2(0, 22))
	for side in 2:
		var key: String = ["you", "opp"][side]; var t: Dictionary = Player.TEAM[[m.you(), m.opp()][side]]
		var p := PanelContainer.new(); var s := StyleBoxFlat.new(); s.bg_color = Color(INK, 0.88); s.set_corner_radius_all(22); s.set_content_margin_all(22); s.border_width_top = 12; s.border_color = t["c"][0].lightened(0.1); p.add_theme_stylebox_override("panel", s); p.custom_minimum_size = Vector2(404, 0)
		var v := _box(true, 4); p.add_child(v)
		v.add_child(_label("YOUR SIDE" if side == 0 else "AGAINST", semi, 26, Color(CREAM, 0.7)))
		var h := _box(false, 10); v.add_child(h)
		for d in [-1, 1]:
			var b := _button("<" if d < 0 else ">"); b.custom_minimum_size = Vector2(66, 72)
			b.pressed.connect(func():
				m.opts[key] = posmod(m.opts[key] + d, 4)
				if m.you() == m.opp(): m.opts[key] = posmod(m.opts[key] + d, 4)
				m.front("teams"))
			h.add_child(b)
			if d < 0:
				var n := _label(t["name"], bold, 58, t["c"][1] if t["c"][1].get_luminance() > 0.35 else CREAM); n.size_flags_horizontal = Control.SIZE_EXPAND_FILL; n.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER; h.add_child(n)
		var pl := _label(t["town"], semi, 28, CREAM); pl.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER; v.add_child(pl)
		var ln := _label(t["line"], semi, 25, Color(CREAM, 0.75)); ln.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART; ln.custom_minimum_size = Vector2(350, 64); ln.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER; v.add_child(ln)
		_put(p, Control.PRESET_CENTER_LEFT if side == 0 else Control.PRESET_CENTER_RIGHT, Vector2(48 + _pads.x if side == 0 else -48 - _pads.z, 0))
	var row := _box(false, 18); var lv := _button("Difficulty:  %s" % PACES[m.opts["pace"]]); lv.custom_minimum_size = Vector2(300, 84); row.add_child(lv)
	lv.pressed.connect(func(): m.opts["pace"] = (m.opts["pace"] + 1) % 3; lv.text = "Difficulty:  %s" % PACES[m.opts["pace"]]; option_changed.emit())
	var go := _button("PLAY", true); go.custom_minimum_size = Vector2(300, 84); go.pressed.connect(func(): m.start()); row.add_child(go); _put(row, Control.PRESET_CENTER_BOTTOM, Vector2(0, -26))

func _settings() -> void:
	_shade(Color(INK, 0.72), Color(INK, 0.30), Rect2(0, 0, 1, 1), true); _back()
	var v := _box(true, 16); v.custom_minimum_size.x = 760; v.add_child(_label("SETTINGS", bold, 72, GOLD))
	for o in [["pace", "Difficulty", PACES], ["cam", "Batting camera", ["Behind the bowler", "Behind the batter"]], ["sound", "Sound", ["On", "Off"]]]:
		var b := _button(""); b.alignment = HORIZONTAL_ALIGNMENT_LEFT; v.add_child(b); b.custom_minimum_size.y = 76
		var say := func(): b.text = "%s:   %s" % [o[1], o[2][m.opts[o[0]] % o[2].size()]]
		b.pressed.connect(func(): m.opts[o[0]] = (m.opts[o[0]] + 1) % o[2].size(); say.call(); option_changed.emit()); say.call()
	var r := _button(""); r.alignment = HORIZONTAL_ALIGNMENT_LEFT; r.custom_minimum_size.y = 76; v.add_child(r)
	var tell := func(): r.text = "Timing shift:   none" if m.opts["lag"] == 0 else "Timing shift:   %d ms   (tap to clear)" % m.opts["lag"]
	r.pressed.connect(func(): m.opts["lag"] = 0; tell.call(); option_changed.emit()); tell.call()
	for b in v.get_children():
		if b is Button: (b.get_theme_stylebox("normal") as StyleBoxFlat).bg_color = Color(INK, 0.86); (b.get_theme_stylebox("hover") as StyleBoxFlat).bg_color = Color(INK, 0.86)
	_put(v, Control.PRESET_CENTER, Vector2(0, 0))

func _play_buttons() -> void:
	var h := _box(false, 12); var q := _button("Menu"); q.pressed.connect(func(): m.front("menu")); h.add_child(q)
	if m.mode == "nets":
		var names := ["Any length", "Full", "Good length", "Short"]; var b := _button("Balls:  " + names[m.net_len]); h.add_child(b)
		b.pressed.connect(func(): m.net_len = (m.net_len + 1) % 4; b.text = "Balls:  " + names[m.net_len])
		var f := _button("Suit my timing"); h.add_child(f); f.pressed.connect(func(): m.suit_timing())
	for b: Button in h.get_children():
		b.add_theme_font_size_override("font_size", 27)
		for st in ["normal", "hover"]: (b.get_theme_stylebox(st) as StyleBoxFlat).bg_color = Color(INK, 0.80)
	_put(h, Control.PRESET_TOP_LEFT, Vector2(760 + _pads.x, 26 + _pads.y))

# ------------------------------------------------------------------ how to play: one lesson at a time, with the move shown live
const LESSONS := [
	["straight", "THE STRAIGHT DRIVE", "For a full ball near the stumps.", "Swipe back at the bowler as the ball arrives. The swipe is where the ball goes.", 0.0],
	["cover", "THE COVER DRIVE", "For a full ball outside off stump.", "Move across so the ball is an arm's length away, then swipe towards the covers.", 38.0],
	["cut", "THE CUT", "For a short, wide ball.", "Stay back and swipe square on the off side. It needs room, so don't move too close.", 82.0],
	["late", "THE LATE CUT", "For a wide ball when the slips are empty.", "Swipe behind the batter on the off side and let the pace do the work.", 135.0],
	["pull", "THE PULL", "For a ball that bounces waist high or more.", "Swipe square on the leg side. Get in line with it first.", -85.0],
	["flick", "THE FLICK", "For a ball on the pads.", "Swipe towards the leg side. A gentle one can still find the gap.", -60.0],
	["loft", "GOING OVER THE TOP", "For when you need a six.", "Switch LOFT on, then swipe. Mistime it and you can be caught.", 0.0],
	["block", "THE BLOCK", "For a good ball you don't trust.", "Tap instead of swiping. No runs, but your wicket is safe.", INF],
	["feet", "FEET AND TIMING", "For every ball.", "The gold ring shows where it lands. Hold the joystick forward for full balls, back for short ones. Swipe when the closing ring meets the small one.", 0.0],
	["aim", "BOWLING: AIM", "Before you run in.", "Move the ring with the joystick, pick one of five balls, and set the field. Good length near off stump is hardest to hit. Yorkers stop the big shots.", INF, true],
	["release", "BOWLING: RELEASE", "As the bowler leaps.", "Press BOWL, then tap when the closing ring meets the target. Early drifts full, late drops short, far too late is a no ball. Mix it up: the batter learns.", INF, true],
]

func _how() -> void:
	_shade(Color(INK, 0.94), Color(INK, 0.0), Rect2(0, 0, 0.60, 1)); _back()
	var l: Array = LESSONS[_lesson]; m.lesson(l[0], l.size() > 5)
	var v := _box(true, 14); v.custom_minimum_size.x = 600
	v.add_child(_label("HOW TO PLAY     %d of %d" % [_lesson + 1, LESSONS.size()], semi, 28, Color(CREAM, 0.7)))
	v.add_child(_label(l[1], bold, 66, GOLD)); v.add_child(_label(l[2], semi, 36, MINT))
	var t := _label(l[3], semi, 34, CREAM); t.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART; t.custom_minimum_size = Vector2(600, 180); v.add_child(t)
	var h := _box(false, 14); v.add_child(h)
	for d in [-1, 1]:
		var last: bool = d > 0 and _lesson == LESSONS.size() - 1
		var b := _button("Previous" if d < 0 else ("PLAY" if last else "NEXT"), d > 0); b.custom_minimum_size = Vector2(190, 82); h.add_child(b)
		b.pressed.connect(func():
			if last: _lesson = 0; m.front("menu"); return
			_lesson = posmod(_lesson + d, LESSONS.size()); open("how"))
	_put(v, Control.PRESET_CENTER_LEFT, Vector2(64 + _pads.x, 40))

func _swipe_plan() -> void:                                   # a small ground seen from above, with a finger showing the swipe
	var l: Array = LESSONS[_lesson % LESSONS.size()]; var c := Vector2(size.x - 190 - _pads.z, size.y - 200 - _pads.w); var u := fmod(_clock, 1.6)
	if l.size() > 5: return      # bowling lessons have no swipe
	draw_circle(c, 150, Color(INK, 0.80), true, -1, true); draw_circle(c, 138, Color(0.16, 0.42, 0.16, 0.95), true, -1, true); draw_rect(Rect2(c - Vector2(7, 42), Vector2(14, 84)), Color("d8bd86"))
	var f: float = -1.0 if m.opts["cam"] == 1 else 1.0; var bat := c + Vector2(0, -34) * f; draw_circle(bat, 9, GOLD, true, -1, true)
	if l[4] == INF:
		draw_circle(bat, 14 + 30 * minf(u, 0.8), Color(CREAM, 0.8 - minf(u, 0.8)), false, 6, true); _txt(bold, c + Vector2(0, 108), "TAP", 34, CREAM, 1); return
	var g := Rules.heading(l[4]) * f; var d := Vector2(g.x, g.z); var e := smoothstep(0.1, 0.9, u)
	if e > 0.05: _arrow(bat, bat + d * 96.0 * e, Color(CREAM, clampf((1.6 - u) * 4.0, 0, 1)), 10)
	draw_circle(bat + d * 96.0 * e, 17, Color(GOLD, 0.55 * clampf((1.6 - u) * 4.0, 0, 1)), true, -1, true)
	_txt(semi, c + Vector2(0, -164), "SWIPE", 28, CREAM, 1)

# ------------------------------------------------------------------ cards
func _card(w: float) -> VBoxContainer:
	open("card"); var p := PanelContainer.new(); var s := StyleBoxFlat.new(); s.bg_color = Color(INK, 0.90); s.set_corner_radius_all(26); s.set_content_margin_all(38); p.add_theme_stylebox_override("panel", s)
	p.custom_minimum_size.x = w; var v := _box(); p.add_child(v); _put(p, Control.PRESET_CENTER_LEFT, Vector2(80 + _pads.x, 0)); return v

func show_break() -> void:
	var f: Dictionary = m.first; var v := _card(760)
	v.add_child(_label("CHANGE OVER", bold, 86, GOLD))
	v.add_child(_label("%s made %d for %d" % [Player.TEAM[f["team"]]["name"].capitalize(), f["runs"], f["wickets"]], semi, 42, CREAM))
	v.add_child(_label("You have six balls to make %d" % (f["runs"] + 1) if not f["user"] else "Stop them getting %d from six balls" % (f["runs"] + 1), semi, 36, Color(CREAM, 0.85)))
	var b := _button("BAT" if not f["user"] else "BOWL", true); v.add_child(b); b.pressed.connect(func(): m.second_innings())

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
	var sides := _button("Change sides"); h.add_child(sides); sides.pressed.connect(func(): m.front("teams"))
	var menu := _button("Menu"); h.add_child(menu); menu.pressed.connect(func(): m.front("menu"))
