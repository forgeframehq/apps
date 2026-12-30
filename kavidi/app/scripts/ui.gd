class_name UI
extends RefCounted
## Fonts, colours and ready-made controls, so every screen looks the same.

const CREAM := Color("fdf1d6")
const INK := Color("3a1a08")
const GOLD := Color("f2c566")
## The colours a player can pick; piece_<style>_<key>.png is drawn for each.
const COLORS := {"red": Color("d8302b"), "yellow": Color("f0a818"), "blue": Color("2f62d9"), "green": Color("2a9148"),
	"purple": Color("8a36b8"), "black": Color("34323a")}
const SEAT_DEFAULTS := ["red", "blue", "yellow", "green"]

static var _seat_keys := SEAT_DEFAULTS.duplicate()

static var _fonts := {}


static func font(kind := "body") -> Font:
	if _fonts.is_empty():
		_fonts.head = load("res://assets/fonts/Fraunces-Black.ttf")
		var ext: FontFile = load("res://assets/fonts/NotoSans-SemiBold-Ext.ttf")
		for k in [["body", "NotoSans-SemiBold"], ["bold", "NotoSans-Bold"]]:
			var f: FontFile = load("res://assets/fonts/%s.ttf" % k[1])
			f.fallbacks = [ext]
			_fonts[k[0]] = f
	return _fonts[kind]


static func tex(n: String) -> Texture2D:
	return load("res://assets/art/%s" % (n if "." in n else n + ".png"))


static func label(text: String, size := 40, color := CREAM, kind := "body", outline := 0) -> Label:
	var l := Label.new()
	l.text = text
	l.add_theme_font_override("font", font(kind))
	l.add_theme_font_size_override("font_size", size)
	l.add_theme_color_override("font_color", color)
	if outline:
		l.add_theme_color_override("font_outline_color", Color(0.10, 0.04, 0.01, 0.92))
		l.add_theme_constant_override("outline_size", outline)
	l.vertical_alignment = VERTICAL_ALIGNMENT_CENTER
	return l


## Wrapping text for panels.
static func para(text: String, size := 38, color := CREAM) -> Label:
	var l := label(text, size, color)
	l.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	l.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	return l


## Nine-patch from art/compose.py: `pad` is the shadow drawn outside the control.
static func patch(n: String, margin: Vector2, pad: float, content := Vector2(40, 20)) -> StyleBoxTexture:
	var s := StyleBoxTexture.new()
	s.texture = tex(n)
	s.texture_margin_left = margin.x
	s.texture_margin_right = margin.x
	s.texture_margin_top = margin.y
	s.texture_margin_bottom = margin.y
	s.set_expand_margin_all(pad)
	s.content_margin_left = content.x
	s.content_margin_right = content.x
	s.content_margin_top = content.y
	s.content_margin_bottom = content.y
	return s


## The big pill buttons. They are always 128 high, the height the picture is drawn for.
static func pill(text: String, gold := true, size := 52) -> Button:
	var b := Button.new()
	b.text = text
	b.custom_minimum_size = Vector2(0, 128)
	b.focus_mode = Control.FOCUS_NONE
	var n := "btn_gold" if gold else "btn_teal"
	b.add_theme_stylebox_override("normal", patch(n, Vector2(80, 79), 16))
	b.add_theme_stylebox_override("hover", patch(n, Vector2(80, 79), 16))
	b.add_theme_stylebox_override("pressed", patch(n + "_down", Vector2(80, 79), 16))
	var off := patch(n, Vector2(80, 79), 16)
	off.modulate_color = Color(0.62, 0.62, 0.62, 0.9)
	b.add_theme_stylebox_override("disabled", off)
	b.add_theme_font_override("font", font("head"))
	b.add_theme_font_size_override("font_size", size)
	for st in ["font_color", "font_hover_color", "font_pressed_color", "font_focus_color"]:
		b.add_theme_color_override(st, INK if gold else CREAM)
	b.add_theme_color_override("font_disabled_color", Color(CREAM, 0.6))
	b.clip_text = true
	b.pressed.connect(func(): Sfx.play("tap"))
	return b


static func round_button(icon: String, what: String) -> Button:
	var b := Button.new()
	b.custom_minimum_size = Vector2(104, 104)
	b.size = Vector2(104, 104)
	b.focus_mode = Control.FOCUS_NONE
	b.tooltip_text = what
	var s := patch("round_dark", Vector2(63, 63), 12, Vector2(26, 26))
	for st in ["normal", "hover", "pressed"]:
		b.add_theme_stylebox_override(st, s)
	b.icon = load("res://assets/icons/%s.svg" % icon)
	b.expand_icon = true
	b.add_theme_color_override("icon_pressed_color", GOLD)
	b.pressed.connect(func(): Sfx.play("tap"))
	return b


static func panel(content := Vector2(44, 36)) -> PanelContainer:
	var p := PanelContainer.new()
	p.add_theme_stylebox_override("panel", patch("panel", Vector2(62, 62), 16, content))
	return p


static func column(gap := 24) -> VBoxContainer:
	var c := VBoxContainer.new()
	c.add_theme_constant_override("separation", gap)
	return c


static func row(gap := 20) -> HBoxContainer:
	var c := HBoxContainer.new()
	c.add_theme_constant_override("separation", gap)
	return c


static func picture(t: Texture2D, size: Vector2) -> TextureRect:
	var r := TextureRect.new()
	r.texture = t
	r.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	r.stretch_mode = TextureRect.STRETCH_KEEP_ASPECT_CENTERED
	r.custom_minimum_size = size
	r.mouse_filter = Control.MOUSE_FILTER_IGNORE
	return r


## The colours of the game about to be shown, from its [{seat, color}...].
static func seat_colors_from(players: Array) -> void:
	_seat_keys = SEAT_DEFAULTS.duplicate()
	for p in players:
		if COLORS.has(p.get("color")):
			_seat_keys[p.seat] = p.color


static func seat_color(seat: int) -> Color:
	return COLORS[_seat_keys[seat]]


static func piece_tex(seat: int) -> Texture2D:
	return piece_in(_seat_keys[seat])


static func piece_in(key: String) -> Texture2D:
	return tex("piece_%s_%s" % [Prefs.v.pieces, key])


static func flat(color: Color, radius := 0, border := 0, border_color := GOLD) -> StyleBoxFlat:
	var s := StyleBoxFlat.new()
	s.bg_color = color
	s.set_corner_radius_all(radius)
	s.set_border_width_all(border)
	s.border_color = border_color
	s.anti_aliasing_size = 1.5
	return s


## A row of choices, one gold: options = [[value, "Text"]...]
static func segments(options: Array, current, picked: Callable) -> PanelContainer:
	var p := PanelContainer.new()
	var box := flat(Color("06282a"), 48, 4)
	box.set_content_margin_all(6)
	p.add_theme_stylebox_override("panel", box)
	var r := row(4)
	p.add_child(r)
	var group := ButtonGroup.new()
	for o in options:
		var b := Button.new()
		b.toggle_mode = true
		b.button_group = group
		b.text = o[1]
		b.button_pressed = o[0] == current
		b.size_flags_horizontal = Control.SIZE_EXPAND_FILL
		b.custom_minimum_size = Vector2(0, 84)
		b.focus_mode = Control.FOCUS_NONE
		b.clip_text = true
		for st in ["normal", "hover"]:
			b.add_theme_stylebox_override(st, flat(Color(0, 0, 0, 0), 42))
		for st in ["pressed", "hover_pressed"]:
			b.add_theme_stylebox_override(st, flat(Color("e9b550"), 42))
		b.add_theme_font_override("font", font("bold"))
		b.add_theme_font_size_override("font_size", 38)
		for c in ["font_color", "font_hover_color"]:
			b.add_theme_color_override(c, CREAM)
		for c in ["font_pressed_color", "font_hover_pressed_color"]:
			b.add_theme_color_override(c, INK)
		b.pressed.connect(func():
			Sfx.play("tap")
			picked.call(o[0]))
		r.add_child(b)
	return p


## A labelled on/off line bound to a preference.
static func toggle(text: String, key: String, note := "") -> Control:
	var b := Button.new()
	b.toggle_mode = true
	b.button_pressed = Prefs.v[key]
	b.focus_mode = Control.FOCUS_NONE
	for st in ["normal", "hover", "pressed", "hover_pressed"]:
		b.add_theme_stylebox_override(st, StyleBoxEmpty.new())
	var r := row(24)
	r.set_anchors_preset(Control.PRESET_FULL_RECT)
	r.mouse_filter = Control.MOUSE_FILTER_IGNORE
	var words := column(0)
	words.size_flags_horizontal = Control.SIZE_EXPAND_FILL
	words.alignment = BoxContainer.ALIGNMENT_CENTER
	words.mouse_filter = Control.MOUSE_FILTER_IGNORE
	words.add_child(para(text, 40))
	if note:
		words.add_child(para(note, 30, Color(CREAM, 0.72)))
	r.add_child(words)
	var sw := Switch.new()
	sw.on = b.button_pressed
	r.add_child(sw)
	b.add_child(r)
	# a Button does not size itself to its children
	var fit := func(): b.custom_minimum_size.y = maxf(92, r.get_combined_minimum_size().y)
	r.minimum_size_changed.connect(fit)
	fit.call_deferred()
	b.toggled.connect(func(on: bool):
		Prefs.put(key, on)
		sw.on = on
		sw.queue_redraw()
		Sfx.play("tap"))
	return b


class Switch extends Control:
	var on := false

	func _init() -> void:
		custom_minimum_size = Vector2(112, 62)
		size_flags_vertical = Control.SIZE_SHRINK_CENTER
		mouse_filter = Control.MOUSE_FILTER_IGNORE

	func _draw() -> void:
		draw_style_box(UI.flat(Color("e9b550") if on else Color("0b3335"), 31, 3), Rect2(Vector2.ZERO, size))
		draw_circle(Vector2(size.x - 31 if on else 31.0, 31), 22, UI.CREAM if on else Color("7fa09a"), true, -1, true)
