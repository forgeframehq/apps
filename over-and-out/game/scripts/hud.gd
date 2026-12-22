class_name Hud
extends Control
## Everything on the glass: score strip, joystick, swipe pad, timing bar, field map, menu and result card.

signal play_pressed
signal swiped(dir: Vector2, tap: bool)       # screen direction, y down
signal option_changed

const INK := Color("0b1f2e"); const CREAM := Color("fff4dc"); const GOLD := Color("ffc428"); const CORAL := Color("e4572e"); const TEAL := Color("1c7fa8")
var bold: Font = load("res://art/BarlowCondensed-ExtraBold.ttf")
var semi: Font = load("res://art/BarlowCondensed-SemiBold.ttf")
var m: Node                                  # the match
var stick := Vector2.ZERO                    # -1..1, y down
var loft := false
var playing := false
var banner := ""; var banner_sub := ""; var banner_t := 0.0; var banner_c := GOLD
var timing := 0.0; var timing_word := ""; var timing_t := 0.0
var chip := ""; var chip_t := 0.0
var hint := ""
var map_on := true
var trace: PackedVector2Array = []; var trace_t := 0.0
var _stick_id := -1; var _stick_at := Vector2.ZERO
var _swipe_id := -1; var _swipe_from := Vector2.ZERO; var _swipe_done := false; var _swipe_ms := 0
var _menu: Control; var _card: Control; var _how: Control
var _pads := Vector4.ZERO
var _ctl := 1.0

func _ready() -> void:
	mouse_filter = Control.MOUSE_FILTER_IGNORE; _fit(); get_viewport().size_changed.connect(_fit)
	_build_menu()

func _fit() -> void: position = Vector2.ZERO; size = get_viewport_rect().size

func _insets() -> void:                       # keep clear of camera cut-outs
	var win := Vector2(DisplayServer.window_get_size()); var safe := DisplayServer.get_display_safe_area()
	if win.x < 1.0 or safe.size.x <= 0 or OS.get_name() != "Android": return
	var k := size.x / win.x
	_pads = Vector4(clampf(safe.position.x * k, 0, 120), clampf(safe.position.y * k, 0, 60), clampf((win.x - safe.end.x) * k, 0, 120), clampf((win.y - safe.end.y) * k, 0, 60))

# ------------------------------------------------------------------ touch
func stick_home() -> Vector2: return Vector2(170 + _pads.x, size.y - 165 - _pads.w)
func loft_home() -> Vector2: return Vector2(size.x - 130 - _pads.z, size.y - 125 - _pads.w)

func _unhandled_input(e: InputEvent) -> void:
	if not playing: return
	if e is InputEventScreenTouch:
		if e.pressed:
			if e.position.distance_to(loft_home()) < 82:
				loft = not loft; m.sfx.hit("tick", -6.0, 1.2 if loft else 0.9); return
			if e.position.x < size.x * 0.40 and _stick_id < 0:
				_stick_id = e.index
				_stick_at = stick_home() if e.position.distance_to(stick_home()) < 150 else e.position
				_drag_stick(e.position)
			elif _swipe_id < 0:
				_swipe_id = e.index; _swipe_from = e.position; _swipe_done = false; _swipe_ms = Time.get_ticks_msec(); trace = [e.position]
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
	banner_t -= real; timing_t -= real; chip_t -= real
	if _swipe_id < 0: trace_t -= real
	_insets(); queue_redraw()

# ------------------------------------------------------------------ drawing
func _plate(r: Rect2, c: Color, rad := 12.0) -> void:
	var s := StyleBoxFlat.new(); s.bg_color = c; s.set_corner_radius_all(int(rad)); s.anti_aliasing = true; draw_style_box(s, r)

func _txt(f: Font, p: Vector2, t: String, s: int, c: Color, al := 0) -> float:      # al: 0 left, 1 centre, 2 right; p = baseline
	var w := f.get_string_size(t, HORIZONTAL_ALIGNMENT_LEFT, -1, s).x
	draw_string(f, p - Vector2(w * al * 0.5, 0), t, HORIZONTAL_ALIGNMENT_LEFT, -1, s, c); return w

func _draw() -> void:
	if not playing: return
	_score()
	_ctl = move_toward(_ctl, 1.0 if m.wants_touch() else 0.0, 0.12)
	if _ctl > 0.02: draw_set_transform(Vector2(0, (1.0 - _ctl) * 260.0)); _controls(); draw_set_transform(Vector2.ZERO)
	if map_on: _map()
	if timing_t > 0.0 and banner_t <= 0.0: _timing(minf(1.0, timing_t * 4.0))
	if chip_t > 0.0:
		var w := semi.get_string_size(chip, HORIZONTAL_ALIGNMENT_LEFT, -1, 30).x + 44; var a := minf(1.0, chip_t * 3.0)
		_plate(Rect2(24 + _pads.x, 104 + _pads.y, w, 46), Color(INK, 0.82 * a), 10); _txt(semi, Vector2(46 + _pads.x, 137 + _pads.y), chip, 30, Color(CREAM, a))
	if banner_t > 0.0: _banner()
	if hint != "" and banner_t <= 0.0:
		var w := semi.get_string_size(hint, HORIZONTAL_ALIGNMENT_LEFT, -1, 32).x + 56
		_plate(Rect2(size.x / 2 - w / 2, 112 + _pads.y, w, 54), Color(INK, 0.80), 14); _txt(semi, Vector2(size.x / 2, 150 + _pads.y), hint, 32, CREAM, 1)

func _score() -> void:
	var x := 24.0 + _pads.x; var y := 20.0 + _pads.y
	_plate(Rect2(x, y, 700, 70), Color(INK, 0.90), 14)
	_plate(Rect2(x, y, 14, 70), Player.TEAM["herons"][0].lightened(0.15), 6)
	_txt(semi, Vector2(x + 32, y + 47), "HERONS", 34, CREAM)
	_txt(bold, Vector2(x + 142, y + 53), "%d/%d" % [m.runs, m.wickets], 52, GOLD)
	for i in 6 + m.extras:                                   # this over, ball by ball
		if i > 8: break
		var step := 44.0 if m.extras == 0 else 264.0 / (6 + mini(m.extras, 3))
		var c := Vector2(x + 268 + i * step, y + 35)
		if i < m.log.size():
			var s: String = m.log[i]
			var col: Color = CORAL if s == "W" else (GOLD if s in ["4", "6"] else CREAM)
			draw_circle(c, 17, col, true, -1, true); _txt(bold, c + Vector2(0, 9), s, 25 if s.length() < 2 else 20, INK, 1)
		else: draw_arc(c, 15, 0, TAU, 28, Color(CREAM, 0.45), 2.5, true)
	var need: int = maxi(0, m.target - m.runs); var left: int = 6 - m.balls
	_txt(semi, Vector2(x + 606, y + 30), "NEED", 22, Color(CREAM, 0.75), 1)
	_txt(bold, Vector2(x + 606, y + 60), "%d off %d" % [need, left] if need > 0 else "WON", 32, CREAM, 1)

func _controls() -> void:
	var c := _stick_at if _stick_id >= 0 else stick_home()
	draw_circle(c, 92, Color(INK, 0.34), true, -1, true); draw_arc(c, 92, 0, TAU, 48, Color(CREAM, 0.55), 3, true)
	for a in 4:
		var d := Vector2.RIGHT.rotated(a * PI / 2); var p := c + d * 74; var n := d.orthogonal()
		draw_colored_polygon([p + d * 9, p + n * 9, p - n * 9], Color(CREAM, 0.6))
	draw_circle(c + stick * 56, 38, Color(CREAM, 0.90), true, -1, true); draw_arc(c + stick * 56, 38, 0, TAU, 32, Color(INK, 0.4), 2, true)
	_txt(semi, c + Vector2(0, 122), "MOVE", 24, Color(CREAM, 0.85), 1)
	var l := loft_home()
	draw_circle(l, 66, Color(GOLD, 0.95) if loft else Color(INK, 0.55), true, -1, true); draw_arc(l, 66, 0, TAU, 44, GOLD if not loft else CREAM, 4, true)
	var ic := INK if loft else CREAM
	draw_arc(l + Vector2(0, 14), 30, PI * 1.08, PI * 1.86, 18, ic, 5, true); draw_colored_polygon([l + Vector2(38, 12), l + Vector2(16, 0), l + Vector2(34, -14)], ic)
	_txt(bold, l + Vector2(0, 38), "LOFT", 26, ic, 1); _txt(semi, l + Vector2(0, 92), "IN THE AIR" if loft else "ALONG THE GROUND", 22, Color(CREAM, 0.85), 1)
	if trace.size() > 1 and (trace_t > 0.0 or _swipe_id >= 0):
		for i in range(1, trace.size()): draw_line(trace[i - 1], trace[i], Color(GOLD, 0.85 * float(i) / trace.size()), 3.0 + 9.0 * i / trace.size(), true)

func _map() -> void:                                          # small field plan, turned the way the camera looks
	var c := Vector2(size.x - 108 - _pads.z, 112 + _pads.y); var k := 84.0 / Ground.RZ
	draw_set_transform(c, 0, Vector2(Ground.RX / Ground.RZ, 1)); draw_circle(Vector2.ZERO, 90, Color(INK, 0.62), true, -1, true); draw_circle(Vector2.ZERO, 84, Color(0.16, 0.42, 0.16, 0.85), true, -1, true); draw_set_transform(Vector2.ZERO)
	var flip: float = m.map_flip()
	draw_rect(Rect2(c - Vector2(2.5, 13), Vector2(5, 26)), Color("d8bd86"))
	for p: Player in m.fielders.values(): draw_circle(c + Vector2(p.position.x, p.position.z) * k * flip, 4.5, CORAL, true, -1, true)
	draw_circle(c + Vector2(m.striker.position.x, m.striker.position.z) * k * flip, 5, GOLD, true, -1, true)
	if m.ball_node.visible: draw_circle(c + (Vector2(m.ball_node.position.x, m.ball_node.position.z) * k * flip).limit_length(98), 3.5, Color.WHITE, true, -1, true)

func _timing(a: float) -> void:
	var c := Vector2(size.x / 2 + 160, 78 + _pads.y); var w := 170.0
	_plate(Rect2(c - Vector2(w + 20, 58), Vector2(w * 2 + 40, 92)), Color(INK, 0.80 * a), 14)
	draw_rect(Rect2(c + Vector2(-w, 4), Vector2(w * 2, 12)), Color(CORAL, a)); draw_rect(Rect2(c + Vector2(-w * 0.71, 4), Vector2(w * 1.42, 12)), Color(GOLD, a)); draw_rect(Rect2(c + Vector2(-w * 0.19, 4), Vector2(w * 0.38, 12)), Color(0.35, 0.85, 0.45, a))
	var x := c.x + timing / 1.4 * w; draw_colored_polygon([Vector2(x, c.y + 1), Vector2(x - 10, c.y - 13), Vector2(x + 10, c.y - 13)], Color(CREAM, a)); draw_rect(Rect2(x - 2, c.y, 4, 20), Color(CREAM, a))
	_txt(bold, c + Vector2(0, -22), timing_word, 34, Color(CREAM, a), 1); _txt(semi, c + Vector2(-w, -22), "EARLY", 20, Color(CREAM, 0.6 * a)); _txt(semi, c + Vector2(w, -22), "LATE", 20, Color(CREAM, 0.6 * a), 2)

func _banner() -> void:
	var a := minf(1.0, banner_t * 4.0); var y := size.y * 0.27; var h := 128.0 if banner_sub != "" else 100.0
	draw_colored_polygon([Vector2(size.x * 0.27, y - 78), Vector2(size.x * 0.75, y - 78), Vector2(size.x * 0.73, y - 78 + h), Vector2(size.x * 0.25, y - 78 + h)], Color(INK, 0.86 * a))
	draw_colored_polygon([Vector2(size.x * 0.27, y - 78), Vector2(size.x * 0.28, y - 78), Vector2(size.x * 0.26, y - 78 + h), Vector2(size.x * 0.25, y - 78 + h)], Color(banner_c, a))
	_txt(bold, Vector2(size.x / 2, y + 6), banner, 84, Color(banner_c, a), 1)
	if banner_sub != "": _txt(semi, Vector2(size.x / 2, y + 40), banner_sub, 32, Color(CREAM, a), 1)

# ------------------------------------------------------------------ menu and cards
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

func _panel(w: float) -> Array:
	var root := Control.new(); root.set_anchors_preset(Control.PRESET_FULL_RECT); root.mouse_filter = Control.MOUSE_FILTER_STOP; add_child(root)
	var p := PanelContainer.new(); var s := StyleBoxFlat.new(); s.bg_color = Color(INK, 0.88); s.set_corner_radius_all(26); s.set_content_margin_all(38); p.add_theme_stylebox_override("panel", s)
	p.custom_minimum_size.x = w; root.add_child(p)
	var v := VBoxContainer.new(); v.add_theme_constant_override("separation", 14); p.add_child(v)
	return [root, p, v]

func _build_menu() -> void:
	var a := _panel(560); _menu = a[0]; var p: PanelContainer = a[1]; var v: VBoxContainer = a[2]
	p.set_anchors_and_offsets_preset(Control.PRESET_CENTER_LEFT); p.grow_vertical = Control.GROW_DIRECTION_BOTH; p.offset_left = 90; p.offset_right = 650
	v.add_child(_label("OVER & OUT", bold, 104, GOLD))
	v.add_child(_label("One over. A target. Two wickets to lose.", semi, 32, CREAM))
	var play := _button("PLAY THE OVER", true); play.pressed.connect(func(): play_pressed.emit()); v.add_child(play)
	for o in [["pace", "Bowling", ["Gentle", "Club", "Fierce"]], ["cam", "Camera", ["TV", "Batter's end"]], ["sound", "Sound", ["On", "Off"]]]:
		var b := _button(""); b.alignment = HORIZONTAL_ALIGNMENT_LEFT; v.add_child(b)
		var draw := func(): b.text = "%s:  %s" % [o[1], o[2][m.opts[o[0]]]]
		b.pressed.connect(func(): m.opts[o[0]] = (m.opts[o[0]] + 1) % o[2].size(); draw.call(); option_changed.emit())
		draw.call_deferred()
	var h := _button("How to play"); h.alignment = HORIZONTAL_ALIGNMENT_LEFT; v.add_child(h); h.pressed.connect(show_how)

func show_how(then_play := false) -> void:
	if _how: _how.queue_free()
	var a := _panel(980); _how = a[0]; var p: PanelContainer = a[1]; var v: VBoxContainer = a[2]
	p.set_anchors_and_offsets_preset(Control.PRESET_CENTER); p.grow_horizontal = Control.GROW_DIRECTION_BOTH; p.grow_vertical = Control.GROW_DIRECTION_BOTH
	v.add_child(_label("HOW TO BAT", bold, 60, GOLD))
	for t in ["Left thumb: move the batter with the joystick to get in line with the ball.", "Right thumb: swipe where you want the ball to go, as it reaches the bat.", "A gold ring on the pitch shows where the ball will land.", "LOFT on: hit over the fielders, but you can be caught. A tap blocks the ball.", "The map, top right, shows the gaps. The bar shows if you were early or late."]:
		var l := _label(t, semi, 32, CREAM); l.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART; l.custom_minimum_size.x = 900; v.add_child(l)
	var b := _button("GOT IT", true); v.add_child(b)
	b.pressed.connect(func(): _how.queue_free(); _how = null; if then_play: play_pressed.emit())

func show_menu(v: bool) -> void:
	_menu.visible = v; playing = not v
	if _card: _card.queue_free(); _card = null

func show_result(won: bool, tie: bool, line: String, stats: String) -> void:
	playing = false
	var a := _panel(760); _card = a[0]; var p: PanelContainer = a[1]; var v: VBoxContainer = a[2]
	p.set_anchors_and_offsets_preset(Control.PRESET_CENTER_LEFT); p.grow_vertical = Control.GROW_DIRECTION_BOTH; p.offset_left = 90; p.offset_right = 850
	v.add_child(_label("CHASED IT!" if won else ("TIED!" if tie else "SO CLOSE" if m.target - m.runs <= 3 else "NOT THIS TIME"), bold, 92, GOLD if won or tie else CORAL))
	v.add_child(_label(line, semi, 38, CREAM)); v.add_child(_label(stats, semi, 28, Color(CREAM, 0.75)))
	var h := HBoxContainer.new(); h.add_theme_constant_override("separation", 16); v.add_child(h)
	var again := _button("ANOTHER OVER", true); h.add_child(again); again.pressed.connect(func(): play_pressed.emit())
	var menu := _button("Menu"); h.add_child(menu); menu.pressed.connect(func(): m.to_menu())
