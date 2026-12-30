extends Control
## Splash, title, set-up, settings and rules pages. Every screen is laid out in a column 1080 wide
## and at least 1860 high, which is scaled and centred to fit the phone inside its safe area.

const COL_W := 1080.0
const MIN_H := 1860.0

const GET_IT := "https://github.com/forgeframehq/apps/releases/download/kavidi-latest/Kavidi.apk"
const RULES := [
	["Aim", "Bring your pieces from the START square in your colour, round the board and into HOME in the middle. First side home wins."],
	["Throw the cowries", "Tap the button, or hold it to shake and let go to throw. Count the shells that land mouth up."],
	["#table", ""],
	["Getting in", "Only a %ENTRY% brings a piece in, one piece for each throw. It lands on the crossed square beside your START."],
	["The way round", "Follow the arrows: round the outside, then inwards the other way to HOME. Press any piece to light up its whole way. HOME needs the exact throw."],
	["Capturing", "Land on a rival to send them back to START, and throw again. If two are standing there, both go back. You must capture at least once before you may go inside. Until then your pieces go round again."],
	["Throw again", "A 4, an 8 or a capture gives you another throw."],
	["Three in a row", "A third 4 or 8 in a row loses the turn, and the moves from all three throws are taken back."],
	["Safe places", "Nobody can be captured on a crossed square."],
	["Classic and Blitz", "Classic has 4 pieces each. Blitz has 2 each, for a short game. Play either on the 5 × 5 or the 7 × 7 board: the rules are always the same."],
	["One game, many names", "The same game is loved all over India: Chowka Bara, Ashta Chamma, Katte Mane, Changa Po, Thaayam and more."],
]

var _bg: NinePatchRect
var _shade: TextureRect
var _stage: Control               # the scaled column
var _screen: Control
var _over: Control                # panels on top of the screen
var _name := ""
var _setup_cpu := true
var _was_in := false               # we got into the room we asked for
var _found: VBoxContainer          # rooms on this Wi-Fi, on the join page
var _picking := 0                  # the player whose colours are open on the set-up page


func _ready() -> void:
	set_anchors_preset(PRESET_FULL_RECT)
	_bg = NinePatchRect.new()
	_bg.patch_margin_top = 780
	_bg.patch_margin_bottom = 760
	add_child(_bg)
	_shade = TextureRect.new()
	var g := Gradient.new()
	g.offsets = PackedFloat32Array([0.0, 0.16, 0.34, 0.72, 1.0])
	g.colors = PackedColorArray([Color(0.08, 0.02, 0.05, 0.62), Color(0.08, 0.02, 0.05, 0.22), Color(0.08, 0.02, 0.05, 0.10),
		Color(0.08, 0.02, 0.05, 0.10), Color(0.05, 0.01, 0.02, 0.55)])
	var gt := GradientTexture2D.new()
	gt.gradient = g
	gt.width = 4
	gt.height = 256
	gt.fill_to = Vector2(0, 1)
	_shade.texture = gt
	_shade.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
	_shade.set_anchors_preset(PRESET_FULL_RECT)
	_shade.mouse_filter = MOUSE_FILTER_IGNORE
	add_child(_shade)
	_stage = Stage.new()
	_stage.owner_main = self
	add_child(_stage)
	Net.room_changed.connect(_on_room_changed)
	Net.nearby_changed.connect(func(): if _name == "join": _fill_nearby())
	Net.game_opened.connect(_open_net_game)
	Net.game_missed.connect(func():
		if _name == "game" and (_screen as GameScreen).rules.winner < 0:
			show_room()
			_tell("Welcome back", "The game ended while this phone was away."))
	Net.closed.connect(func(why):
		if _was_in: show_together()
		else: show_join()
		if why: _tell("Room closed" if _was_in else "Could not join", why))
	get_viewport().size_changed.connect(_fit)
	_fit()
	if OS.get_cmdline_user_args().has("--nosplash"):
		show_title()
	else:
		_splash()


class Stage extends Control:
	var owner_main: Control


func safe_rect() -> Rect2:
	var full := get_viewport_rect().size
	var win := Vector2(DisplayServer.window_get_size())
	if win.x <= 0 or not OS.has_feature("mobile"):
		return Rect2(Vector2.ZERO, full)
	var safe := Rect2(DisplayServer.get_display_safe_area())
	var k := full.x / win.x
	var top := clampf(safe.position.y * k, 0, full.y * 0.12)
	var low := clampf(full.y - safe.end.y * k, 0, full.y * 0.10)
	return Rect2(0, top, full.x, full.y - top - low)


func _fit() -> void:
	var full := get_viewport_rect().size
	var r := safe_rect()
	var k := minf(r.size.x / COL_W, r.size.y / MIN_H)
	_stage.scale = Vector2(k, k)
	_stage.size = Vector2(COL_W, r.size.y / k)
	_stage.position = Vector2((full.x - COL_W * k) / 2, r.position.y)
	# the calm middle of the picture stretches; the scenery above and below keeps its shape
	var bk := full.x / 1080.0
	var bh := maxf(full.y / bk, 1600.0)
	_bg.scale = Vector2(bk, bk)
	_bg.size = Vector2(1080, bh)
	_bg.position = Vector2(0, (full.y - bh * bk) / 2)
	if _screen and _name != "game" and _name != "splash":
		call("show_" + _name)
	elif _screen and _name == "game":
		_rebuild_game()


func _swap(n: String, s: Control) -> void:
	close_over()
	if _screen:
		_screen.queue_free()
		_stage.remove_child(_screen)
	_name = n
	_screen = s
	s.size = _stage.size
	_stage.add_child(s)
	_bg.texture = UI.tex("bg_%s.jpg" % Prefs.background())
	_bg.visible = true


func _page() -> Control:
	return Control.new()  # _swap gives it the column's size


func _place(parent: Control, c: Control, r: Rect2) -> Control:
	parent.add_child(c)
	c.position = r.position
	c.size = r.size
	return c


# --- splash and title ----------------------------------------------------

func _splash() -> void:
	var c := _page()
	_name = "splash"
	_screen = c
	c.size = _stage.size
	_stage.add_child(c)
	_bg.visible = false
	_shade.visible = false
	var l: Control = _place(c, UI.picture(UI.tex("forgeframe"), Vector2.ZERO), Rect2(170, _stage.size.y / 2 - 400, 740, 680))
	l.modulate.a = 0
	var tw := create_tween()
	tw.tween_property(l, "modulate:a", 1.0, 0.45)
	tw.tween_interval(1.1)
	tw.tween_property(l, "modulate:a", 0.0, 0.35)
	tw.tween_callback(func():
		_shade.visible = true
		show_title())


func show_title() -> void:
	var c := _page()
	_swap("title", c)
	var h := _stage.size.y
	var spare := h - MIN_H
	var y := 40.0 + spare * 0.12
	_place(c, UI.picture(UI.tex("logo"), Vector2.ZERO), Rect2(150, y, 780, 390))
	var gear := UI.round_button("gear", "Settings")
	gear.pressed.connect(show_settings)
	_place(c, gear, Rect2(950, 30, 104, 104))
	y += 380 + spare * 0.08
	# the board picture fills whatever lies between the logo and the buttons
	var room := h - 178 - (3 * 128 + 2 * 26.0) - y - 10
	var tall := minf(room, 1130.0)
	_place(c, UI.picture(UI.tex("title_board"), Vector2.ZERO), Rect2(540 - tall * 0.525, y + (room - tall) * 0.4, tall * 1.05, tall))

	var col := UI.column(26)
	var saved := Prefs.load_game()
	if not saved.is_empty():
		var b := _menu_button("Continue game", "resume", true)
		b.pressed.connect(func(): _resume(saved))
		col.add_child(b)
	var cpu := _menu_button("Play vs Computer", "computer", saved.is_empty())
	cpu.pressed.connect(func():
		_setup_cpu = true
		show_setup())
	col.add_child(cpu)
	var fr := _menu_button("Play with Friends", "friends", false)
	fr.pressed.connect(show_together)
	col.add_child(fr)
	if saved.is_empty():
		var on := _menu_button("Join a room", "globe", false)
		on.pressed.connect(func():
			if Prefs.v.nick: show_join()
			else: show_together())
		col.add_child(on)
	var need := 3 * 128 + 2 * 26.0
	_place(c, col, Rect2(110, h - 178 - need, 860, need))
	var how := Button.new()
	how.flat = true
	how.focus_mode = FOCUS_NONE
	how.text = "How to Play"
	how.icon = load("res://assets/icons/book.svg")
	how.add_theme_constant_override("icon_max_width", 56)
	how.add_theme_constant_override("h_separation", 18)
	how.add_theme_constant_override("outline_size", 14)
	how.add_theme_color_override("font_outline_color", Color(0.1, 0.04, 0.01, 0.9))
	how.add_theme_font_override("font", UI.font("bold"))
	how.add_theme_font_size_override("font_size", 46)
	how.add_theme_color_override("font_color", UI.CREAM)
	how.pressed.connect(func():
		Sfx.play("tap")
		show_howto())
	how.alignment = HORIZONTAL_ALIGNMENT_LEFT
	_place(c, how, Rect2(350, h - 146, 400, 90))
	var v := UI.label("v" + ProjectSettings.get_setting("application/config/version"), 26, Color(UI.CREAM, 0.8), "body", 8)
	v.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	_place(c, v, Rect2(340, h - 48, 400, 36))


func _menu_button(text: String, icon: String, gold: bool) -> Button:
	var b := UI.pill(text, gold, 50)
	b.icon = load("res://assets/icons/%s.svg" % icon)
	b.add_theme_constant_override("icon_max_width", 76)
	b.add_theme_constant_override("h_separation", 34)
	b.alignment = HORIZONTAL_ALIGNMENT_LEFT
	for st in ["normal", "hover", "pressed", "disabled"]:
		var s: StyleBox = b.get_theme_stylebox(st)
		s.content_margin_left = 84
	if gold:
		for st in ["icon_normal_color", "icon_hover_color", "icon_pressed_color"]:
			b.add_theme_color_override(st, Color("5a2c0c"))
			# the pictures are cream; darken them for the gold button
		b.icon = _dark_icon(icon)
	return b


func _dark_icon(icon: String) -> Texture2D:
	var img: Image = (load("res://assets/icons/%s.svg" % icon) as Texture2D).get_image()
	if img.is_compressed():
		img.decompress()
	for y in img.get_height():
		for x in img.get_width():
			img.set_pixel(x, y, Color(1, 1, 1, img.get_pixel(x, y).a))
	return ImageTexture.create_from_image(img)


# --- pages with a heading and a scrolling middle --------------------------

func _scroll_page(n: String, title: String, back: Callable, bottom := 0.0) -> VBoxContainer:
	var c := _page()
	_swap(n, c)
	var b := UI.round_button("back", "Back")
	b.pressed.connect(back)
	_place(c, b, Rect2(28, 28, 104, 104))
	var t := UI.label(title, 74, UI.CREAM, "head", 22)
	t.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	t.clip_text = true
	_place(c, t, Rect2(150, 26, 780, 108))
	var s := ScrollContainer.new()
	s.horizontal_scroll_mode = ScrollContainer.SCROLL_MODE_DISABLED
	s.vertical_scroll_mode = ScrollContainer.SCROLL_MODE_SHOW_NEVER
	s.scroll_deadzone = 14
	_place(c, s, Rect2(24, 158, 1032, _stage.size.y - 158 - bottom))
	var m := MarginContainer.new()
	m.size_flags_horizontal = SIZE_EXPAND_FILL
	for k in ["left", "right"]:
		m.add_theme_constant_override("margin_" + k, 26)
	m.add_theme_constant_override("margin_top", 18)
	m.add_theme_constant_override("margin_bottom", 40)
	s.add_child(m)
	var col := UI.column(30)
	m.add_child(col)
	return col


func _section(col: VBoxContainer, title: String) -> VBoxContainer:
	var p := UI.panel(Vector2(40, 32))
	p.mouse_filter = MOUSE_FILTER_PASS
	col.add_child(p)
	var inner := UI.column(20)
	p.add_child(inner)
	if title:
		inner.add_child(UI.label(title, 44, UI.GOLD, "head"))
	return inner


func show_setup() -> void:
	var col := _scroll_page("setup", "Play vs Computer" if _setup_cpu else "Pass and Play", show_title if _setup_cpu else show_together, 176)
	var sz := _section(col, "Game")
	sz.add_child(UI.segments([[5, "5 × 5 quick"], [7, "7 × 7 long"]], Prefs.v.board_size, func(n):
		Prefs.put("board_size", n)
		_refresh_page()))
	sz.add_child(UI.segments([[false, "Classic: 4 pieces"], [true, "Blitz: 2 pieces"]], Prefs.v.blitz, func(on): Prefs.put("blitz", on)))
	var key := "players_cpu" if _setup_cpu else "players_friends"
	var who := _section(col, "Players")
	who.add_child(UI.segments([[2, "2"], [3, "3"], [4, "4"]], Prefs.v[key], func(n):
		Prefs.put(key, n)
		_fill_names(who)))
	_fill_names(who)
	if _setup_cpu:
		var lv := _section(col, "Computer plays")
		lv.add_child(UI.segments([[0, "Easy"], [1, "Clever"]], Prefs.v.level, func(n): Prefs.put("level", n)))
	_looks(col)
	var start := UI.pill("Start Game", true, 64)
	start.pressed.connect(_start)
	_place(_screen, start, Rect2(80, _stage.size.y - 158, 920, 128))


func _fill_names(box: VBoxContainer) -> void:
	for n in box.get_children():
		if n.has_meta("player"):
			box.remove_child(n)
			n.queue_free()
	var list := _players()
	for i in list.size():
		var r := UI.row(24)
		r.set_meta("player", true)
		var piece := _piece_button(list[i].color, i == _picking, 92, "Colour of " + list[i].name)
		piece.pressed.connect(func():
			_picking = -1 if _picking == i else i
			_fill_names(box))
		r.add_child(piece)
		if _setup_cpu:
			var l := UI.label(list[i].name, 42)
			l.size_flags_horizontal = SIZE_EXPAND_FILL
			r.add_child(l)
			r.add_child(UI.label("" if i == 0 else "Computer", 32, Color(UI.CREAM, 0.65)))
		else:
			var e := _edit(list[i].name)
			e.text_changed.connect(func(t: String):
				var names: Array = Prefs.v.names.duplicate()
				names[i] = t.strip_edges() if t.strip_edges() else "Player %d" % (i + 1)
				Prefs.put("names", names))
			r.add_child(e)
		box.add_child(r)
		if i == _picking:
			box.add_child(_color_row(box, i, list))
	var tip := UI.label("Tap a piece to change its colour", 30, Color(UI.CREAM, 0.75))
	tip.set_meta("player", true)
	box.add_child(tip)


## The colours to choose from. One that another player has is dimmed; tapping it swaps the two.
func _color_row(box: VBoxContainer, i: int, list: Array) -> HBoxContainer:
	var r := UI.row(10)
	r.set_meta("player", true)
	for key in UI.COLORS:
		var b := _piece_button(key, key == list[i].color, 112, key.capitalize())
		b.size_flags_horizontal = SIZE_EXPAND_FILL
		if key != list[i].color and list.any(func(p): return p.color == key):
			b.get_child(0).modulate.a = 0.4
		b.pressed.connect(func():
			Prefs.pick_color(i, key)
			_fill_names(box))
		r.add_child(b)
	return r


func _piece_button(key: String, on: bool, side: float, says: String) -> Button:
	var b := Button.new()
	b.focus_mode = FOCUS_NONE
	b.tooltip_text = says
	b.custom_minimum_size = Vector2(side, side)
	b.mouse_filter = MOUSE_FILTER_PASS
	for st in ["normal", "hover", "pressed"]:
		b.add_theme_stylebox_override(st, UI.flat(Color("0d4a48") if on else Color("06282a"), 24, 5 if on else 2, UI.GOLD if on else Color(UI.GOLD, 0.35)))
	var p := UI.picture(UI.piece_in(key), Vector2.ZERO)
	p.set_anchors_and_offsets_preset(PRESET_FULL_RECT, PRESET_MODE_MINSIZE, 8)
	b.add_child(p)
	b.pressed.connect(func(): Sfx.play("tap"))
	return b


func _edit(text: String, hint := "") -> LineEdit:
	var e := LineEdit.new()
	e.text = text
	e.placeholder_text = hint
	e.max_length = 14
	e.size_flags_horizontal = SIZE_EXPAND_FILL
	e.custom_minimum_size.y = 88
	e.select_all_on_focus = true
	e.add_theme_font_override("font", UI.font("body"))
	e.add_theme_font_size_override("font_size", 42)
	e.add_theme_color_override("font_color", UI.CREAM)
	e.add_theme_color_override("font_placeholder_color", Color(UI.CREAM, 0.45))
	var sb := UI.flat(Color("06282a"), 20, 3, Color(UI.GOLD, 0.6))
	sb.content_margin_left = 26
	sb.content_margin_right = 26
	e.add_theme_stylebox_override("normal", sb)
	e.add_theme_stylebox_override("focus", UI.flat(Color(0, 0, 0, 0), 20, 4))
	e.right_icon = load("res://assets/icons/pencil.svg")
	return e


# --- friends: several phones on one Wi-Fi, or one phone passed round -------

func show_together() -> void:
	Net.listen(false)
	var col := _scroll_page("together", "Play with Friends", show_title)
	var a := _section(col, "Each on their own phone")
	a.add_child(UI.para("2 to 4 phones, anywhere with internet or on one Wi-Fi. One makes a room, the others join with its code.", 36))
	var me := _edit(Prefs.v.nick, "Your name")
	me.text_changed.connect(func(t): Prefs.put("nick", Net.clean_name(t)))
	a.add_child(me)
	var go := func(then: Callable):
		if Prefs.v.nick == "":
			me.placeholder_text = "Type your name first"
			me.grab_focus()
		else:
			then.call()
	var make := UI.pill("Make a room")
	make.pressed.connect(go.bind(func():
		Net.host()
		show_room()))
	a.add_child(make)
	var join := UI.pill("Join a room", false)
	join.pressed.connect(go.bind(show_join))
	a.add_child(join)
	var b := _section(col, "All on this phone")
	b.add_child(UI.para("Take turns and pass the phone round.", 36))
	var pass_ := UI.pill("Pass and Play", false)
	pass_.pressed.connect(func():
		_setup_cpu = false
		show_setup())
	b.add_child(pass_)


func show_join() -> void:
	Net.listen(true)
	var col := _scroll_page("join", "Join a Room", show_together)
	_found = _section(col, "Rooms on this Wi-Fi")
	_fill_nearby()
	var b := _section(col, "Or type the room code")
	var e := _edit("", "CODE")
	e.max_length = 6
	e.alignment = HORIZONTAL_ALIGNMENT_CENTER
	e.right_icon = null
	e.custom_minimum_size.y = 130
	e.add_theme_font_size_override("font_size", 76)
	e.text_changed.connect(func(t: String):
		var at := e.caret_column
		e.text = t.to_upper()
		e.caret_column = at)
	b.add_child(e)
	var go := UI.pill("Join")
	var try := func():
		var to: String = Net.address_of(e.text)
		if to: _join(to)
		else: _tell("Check the code", "That is not a room code. It is the letters shown on the phone that made the room.")
	go.pressed.connect(try)
	e.text_submitted.connect(func(_t): try.call())
	b.add_child(go)


func _fill_nearby() -> void:
	for c in _found.get_children().slice(1):
		_found.remove_child(c)
		c.queue_free()
	if Net.nearby.is_empty():
		_found.add_child(UI.para("Looking for rooms...", 38, Color(UI.CREAM, 0.75)))
	for at in Net.nearby:
		var r: Dictionary = Net.nearby[at]
		var b := UI.pill("%s: %s" % [r.name, "playing" if r.playing else "%d of 4 in" % r.count], not r.playing, 46)
		b.pressed.connect(_join.bind(at))
		_found.add_child(b)


func _join(address: String) -> void:
	_was_in = false
	Net.join(address)
	_dialog("Joining...", "Looking for the room.", [["Cancel", func():
		Net.leave()
		close_over()]])


## The waiting room. Whoever made it chooses the game and starts; everybody picks a colour.
func show_room() -> void:
	Net.listen(false)
	_was_in = true
	var col := _scroll_page("room", "Room", _leave_room, 176)
	var top := _section(col, "")
	var t := UI.label("Room code", 38, Color(UI.CREAM, 0.8))
	t.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	top.add_child(t)
	var c := UI.label(" ".join(Net.code.split("")) if Net.code else ". . .", 130, UI.GOLD, "head")
	c.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	top.add_child(c)
	var help := "Opening the room..."
	if Net.online:
		help = "Friends anywhere can join: Play with Friends, Join a room, then this code."
	elif Net.code:
		help = "No internet just now: phones on the same Wi-Fi can join with this code."
	var h := UI.para(help, 32, Color(UI.CREAM, 0.8))
	h.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	top.add_child(h)
	if Net.online:
		var share := UI.row(20)
		var wa := UI.pill("WhatsApp", false, 42)
		wa.pressed.connect(func(): OS.shell_open("https://wa.me/?text=" + _invitation().uri_encode()))
		var cp := UI.pill("Copy invite", false, 42)
		cp.pressed.connect(func():
			DisplayServer.clipboard_set(_invitation())
			cp.text = "Copied")
		for b in [wa, cp]:
			b.size_flags_horizontal = SIZE_EXPAND_FILL
			share.add_child(b)
		top.add_child(share)

	var who := _section(col, "Players: %d of 4" % Net.members.size())
	var mine := ""
	for m in Net.members:
		var r := UI.row(24)
		r.add_child(UI.picture(UI.piece_in(m.color), Vector2(84, 84)))
		var l := UI.label(m.name, 42)
		l.size_flags_horizontal = SIZE_EXPAND_FILL
		l.clip_text = true
		l.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
		r.add_child(l)
		var note := "You" if m.n == Net.me else "Made the room" if m.n == 0 else ""
		r.add_child(UI.label(note, 32, Color(UI.CREAM, 0.65)))
		who.add_child(r)
		if m.n == Net.me:
			mine = m.color
	who.add_child(UI.label("Your colour", 34, Color(UI.CREAM, 0.75)))
	var row := UI.row(10)
	for key in UI.COLORS:
		var b := _piece_button(key, key == mine, 112, key.capitalize())
		b.size_flags_horizontal = SIZE_EXPAND_FILL
		if key != mine and Net.members.any(func(m): return m.color == key):
			b.get_child(0).modulate.a = 0.25
			b.disabled = true
		b.pressed.connect(func(): Net.ask_color(key))
		row.add_child(b)
	who.add_child(row)

	var g := _section(col, "Game")
	if Net.hosting:
		g.add_child(UI.segments([[5, "5 × 5 quick"], [7, "7 × 7 long"]], Net.board_size, func(n):
			Prefs.put("board_size", n)
			Net.set_game(n, Net.blitz)))
		g.add_child(UI.segments([[false, "Classic: 4 pieces"], [true, "Blitz: 2 pieces"]], Net.blitz, func(on):
			Prefs.put("blitz", on)
			Net.set_game(Net.board_size, on)))
	else:
		g.add_child(UI.label("%d × %d board, %s" % [Net.board_size, Net.board_size, "Blitz: 2 pieces" if Net.blitz else "Classic: 4 pieces"], 40))
	var start := UI.pill("Start Game", true, 64)
	if not Net.hosting:
		start.text = "Waiting for %s" % Net.host_name()
		start.disabled = true
		start.add_theme_font_size_override("font_size", 40)
	elif not Net.can_start():
		start.text = "Waiting for players"
		start.disabled = true
		start.add_theme_font_size_override("font_size", 50)
	start.pressed.connect(Net.start)
	_place(_screen, start, Rect2(80, _stage.size.y - 158, 920, 128))


func _invitation() -> String:
	return "Play Kavidi with me! Open Kavidi, tap Play with Friends, then Join a room, and type %s\n\nGet the game (Android): %s" % [Net.code, GET_IT]


func _on_room_changed() -> void:
	if _name == "room":
		(func(): if _name == "room": _refresh_page()).call_deferred()
	elif _name != "game" and Net.in_room and not Net.hosting:
		show_room()


func _leave_room() -> void:
	if Net.hosting and Net.members.size() > 1:
		_dialog("Close the room?", "Everybody else will be sent out of it.", [["Stay", close_over], ["Close the room", _out_of_room]])
	else:
		_out_of_room()


func _out_of_room() -> void:
	Net.leave()
	show_together()


func _open_net_game(r: Rules, list: Array, pending: int) -> void:
	_was_in = true
	UI.seat_colors_from(list)
	var g := GameScreen.new()
	g.rules = r
	g.players = list
	g.net = true
	g.pending = pending
	g.left.connect(show_room)
	g.again.connect(Net.start)
	if _name != "game":
		Prefs.next_background()
	_swap("game", g)


func _tell(title: String, text: String) -> void:
	_dialog(title, text, [["OK", close_over]])


## A box over the page: [[button, what it does]...], the first one gold.
func _dialog(title: String, text: String, buttons: Array) -> void:
	close_over()
	var col := _box(title)
	var p := UI.para(text, 40)
	p.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	col.add_child(p)
	for b in buttons:
		var q := UI.pill(b[0], b == buttons[0])
		q.pressed.connect(b[1])
		col.add_child(q)


func _players() -> Array:
	var out := []
	var n: int = Prefs.v["players_cpu" if _setup_cpu else "players_friends"]
	var names: Array = ["You", "Ravi", "Anu", "Meera"] if _setup_cpu else Prefs.v.names
	for i in n:
		out.append({"seat": Rules.SEATS_FOR[n][i], "name": names[i], "cpu": _setup_cpu and i > 0, "color": Prefs.v.colors[i]})
	return out


## Board, piece and background pickers, used in set-up and in settings.
func _looks(col: VBoxContainer) -> void:
	for row in [["Board", "board", Prefs.BOARDS, 3, func(k): return UI.tex(("thumb5_" if Prefs.v.board_size == 5 else "thumb_") + k), 250],
			["Pieces", "pieces", Prefs.PIECES, 3, func(k): return UI.tex("piece_%s_%s" % [k, Prefs.v.colors[0]]), 170],
			["Background", "background", Prefs.BACKGROUNDS, 4, func(k): return null if k == "mix" else UI.tex("bgthumb_%s.jpg" % k), 300]]:
		var box := _section(col, row[0])
		var grid := GridContainer.new()
		grid.columns = row[3]
		grid.add_theme_constant_override("h_separation", 18)
		grid.add_theme_constant_override("v_separation", 18)
		box.add_child(grid)
		for k in row[2]:
			grid.add_child(_card(row[2][k], row[4].call(k), Prefs.v[row[1]] == k, row[5], func():
				Prefs.put(row[1], k)
				_refresh_page()))


## Draws the page again with the new choice, scrolled where it was.
func _refresh_page() -> void:
	var at: int = _find_scroll().scroll_vertical
	call("show_" + _name)
	_find_scroll().set_deferred("scroll_vertical", at)
	await get_tree().process_frame
	if _find_scroll():
		_find_scroll().scroll_vertical = at


func _find_scroll() -> ScrollContainer:
	for c in _screen.get_children():
		if c is ScrollContainer:
			return c
	return null


func _card(text: String, pic: Texture2D, on: bool, tall: float, picked: Callable) -> Button:
	var b := Button.new()
	b.focus_mode = FOCUS_NONE
	b.tooltip_text = text
	b.size_flags_horizontal = SIZE_EXPAND_FILL
	b.custom_minimum_size = Vector2(0, tall + 72)
	b.mouse_filter = MOUSE_FILTER_PASS
	for st in ["normal", "hover", "pressed"]:
		b.add_theme_stylebox_override(st, UI.flat(Color("0d4a48") if on else Color("06282a"), 24, 6 if on else 2, UI.GOLD if on else Color(UI.GOLD, 0.35)))
	var c := UI.column(4)
	c.set_anchors_and_offsets_preset(PRESET_FULL_RECT, PRESET_MODE_MINSIZE, 12)
	c.mouse_filter = MOUSE_FILTER_IGNORE
	b.add_child(c)
	if pic:
		var p := UI.picture(pic, Vector2(0, tall - 20))
		c.add_child(p)
	else:
		var q := UI.picture(UI.tex("lotus_gold"), Vector2(0, tall - 20))
		c.add_child(q)
	var l := UI.label(text, 28, UI.CREAM, "body")
	l.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	l.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	l.size_flags_vertical = SIZE_EXPAND_FILL
	l.add_theme_constant_override("line_spacing", -8)
	c.add_child(l)
	b.pressed.connect(func():
		Sfx.play("tap")
		picked.call())
	return b


func show_settings() -> void:
	var col := _scroll_page("settings", "Settings", show_title)
	var a := _section(col, "Sound and feel")
	a.add_child(UI.toggle("Sound", "sound"))
	a.add_child(UI.toggle("Vibration", "vibrate"))
	a.add_child(UI.toggle("Quick roll", "quick_roll", "A shorter throw for fast games"))
	a.add_child(UI.toggle("Arrows on the board", "arrows", "Shows which way your pieces travel"))
	a.add_child(UI.toggle("Shake the phone to throw", "shake_phone"))
	_looks(col)
	var z := _section(col, "About")
	z.add_child(UI.para("Kavidi, by ForgeFrame. Version %s." % ProjectSettings.get_setting("application/config/version"), 34))
	var lic := UI.pill("Licences", false, 42)
	lic.pressed.connect(show_licences)
	z.add_child(lic)


func show_licences() -> void:
	var col := _scroll_page("licences", "Licences", show_settings)
	var g := _section(col, "Godot Engine")
	g.add_child(UI.para(Engine.get_license_text(), 26))
	for f in [["Fraunces", "OFL-Fraunces"], ["Noto Sans", "OFL-NotoSans"]]:
		var s := _section(col, f[0])
		s.add_child(UI.para(FileAccess.get_file_as_string("res://assets/fonts/%s.txt" % f[1]), 24))
	var o := _section(col, "Parts used by Godot")
	var lines := PackedStringArray()
	for part in Engine.get_copyright_info():
		for q in part.parts:
			lines.append("%s: %s. %s" % [part.name, ", ".join(q.copyright), q.license])
	o.add_child(UI.para("\n".join(lines), 22))


func show_howto() -> void:
	var col := _scroll_page("howto", "How to Play", show_title)
	for r in RULES:
		if r[0] == "#table":
			var t := _section(col, "")
			for up in [1, 2, 3, 4, 0]:
				var line := UI.row(14)
				for i in 4:
					line.add_child(UI.picture(UI.tex("shell_mouth" if i < up else "shell_back"), Vector2(92, 64)))
				var v: int = Rules.VALUE[up]
				var l := UI.label("Move %d%s" % [v, {4: ". Chamma! Throw again", 8: ". Ashta! Throw again"}.get(v, "")], 36)
				l.size_flags_horizontal = SIZE_EXPAND_FILL
				l.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
				line.add_child(l)
				t.add_child(line)
			continue
		_section(col, r[0]).add_child(UI.para(r[1].replace("%ENTRY%", Rules.entry_words()), 38))


# --- the game ------------------------------------------------------------

func _start() -> void:
	var list := _players()
	var r := Rules.new(list.size(), Prefs.v.board_size, 2 if Prefs.v.blitz else 4)
	Prefs.next_background()
	_open_game(r, list, Prefs.v.level)


func _resume(d: Dictionary) -> void:
	var list := []
	for p in d.get("players", []):
		if p is Dictionary and p.has("seat") and p.has("name"):
			list.append({"seat": int(p.seat), "name": str(p.name), "cpu": bool(p.get("cpu", false)), "color": str(p.get("color", ""))})
	var r := Rules.from_save(d.rules)
	if list.size() != r.seats.size():
		Prefs.clear_game()
		show_title()
		return
	_open_game(r, list, int(d.get("level", 1)))


func _open_game(r: Rules, list: Array, level: int) -> void:
	UI.seat_colors_from(list)
	var g := GameScreen.new()
	g.rules = r
	g.players = list
	g.level = level
	g.left.connect(show_title)
	g.again.connect(func():
		var n := Rules.new(list.size(), r.size, r.pieces)
		Prefs.next_background()
		_open_game(n, list, level))
	_swap("game", g)


## The window changed shape (a foldable opened, split screen): lay the same game out again.
func _rebuild_game() -> void:
	var g := _screen as GameScreen
	if g.net:
		if g.rules.winner < 0 and not is_equal_approx(g.size.y, _stage.size.y):
			Net.sync()
		return
	if g.rules.winner < 0 and not is_equal_approx(g.size.y, _stage.size.y):
		_open_game(Rules.from_save(Prefs.load_game().rules) if not Prefs.load_game().is_empty() else g.rules, g.players, g.level)


func close_over() -> void:
	if _over:
		_over.queue_free()
		_over = null
	get_tree().paused = false


func open_pause() -> void:
	if _over or (_screen as GameScreen).rules.winner >= 0:
		return
	var net: bool = (_screen as GameScreen).net
	var col := _box("Menu" if net else "Paused")
	col.add_child(UI.toggle("Sound", "sound"))
	col.add_child(UI.toggle("Vibration", "vibrate"))
	col.add_child(UI.toggle("Quick roll", "quick_roll"))
	var go := UI.pill("Resume")
	go.pressed.connect(close_over)
	col.add_child(go)
	var out := UI.pill("Leave the game" if net else "Save and leave", false)
	out.pressed.connect(_out_of_room if net else show_title)
	col.add_child(out)
	if net:
		return            # the others play on
	Sfx.rattle(false)
	get_tree().paused = true


## A dimmed page with an empty panel in the middle; returns the column to fill.
func _box(title: String) -> VBoxContainer:
	_over = Control.new()
	_over.process_mode = Node.PROCESS_MODE_ALWAYS
	_over.size = _stage.size
	_stage.add_child(_over)
	var dim := ColorRect.new()
	dim.color = Color(0.05, 0.02, 0.01, 0.66)
	dim.position = Vector2(-2000, -2000)
	dim.size = Vector2(6000, 8000)
	_over.add_child(dim)
	var hold := CenterContainer.new()
	hold.size = _stage.size
	_over.add_child(hold)
	var p := UI.panel(Vector2(60, 52))
	p.custom_minimum_size.x = 860
	hold.add_child(p)
	var col := UI.column(26)
	p.add_child(col)
	var t := UI.label(title, 80 if title.length() < 14 else 62, UI.GOLD, "head")
	t.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	col.add_child(t)
	return col


func _notification(what: int) -> void:
	if what == NOTIFICATION_WM_GO_BACK_REQUEST:
		match _name:
			"title": get_tree().quit()
			"game":
				if _over: close_over()
				elif (_screen as GameScreen).rules.winner >= 0: (_screen as GameScreen).left.emit()
				else: open_pause()
			"licences": show_settings()
			"join": show_together()
			"room":
				if _over: close_over()
				else: _leave_room()
			"setup": show_title() if _setup_cpu else show_together()
			"splash": pass
			_: show_title()
	elif what == NOTIFICATION_APPLICATION_PAUSED and _name == "game" and not _over and not (_screen as GameScreen).net:
		open_pause()
