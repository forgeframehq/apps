class_name GameScreen
extends Control
## One game: whose turn it is, the throw button, the board and the result.
## `players` is [{seat, name, cpu}...] in turn order.

signal left
signal again

var rules: Rules
var players: Array = []
var level := 1

var _board: BoardView
var _shells: Shells
var _chips := {}
var _button: Button
var _status: Label
var _result: Label
var _result_shade: TextureRect
var _result_note: Label
var _banner: Control
var _hint: Control
var _armed := false               # a person may throw now
var _holding := false
var net := false                  # played from several phones: Net says what is thrown and moved
var pending := 0                  # joined between a throw and its move: the number already thrown
var _link: Control
var _quiet := 0.0                 # seconds before the phone can be shaken again

signal _go


func _ready() -> void:
	mouse_filter = MOUSE_FILTER_PASS
	_build()
	if net:
		Net.room_changed.connect(_on_room)
		Net.link_changed.connect(_on_link)
		_on_room()
	_run()


func player(s: int) -> Dictionary:
	for p in players:
		if p.seat == s:
			return p
	return {}


func to_save() -> Dictionary:
	return {"rules": rules.to_save(), "players": players, "level": level}


# --- layout, in a 1080-wide column at least 1860 high ---------------------

func _build() -> void:
	var h := size.y
	# spare height is shared out between the parts, more of it above the tray
	var spare := maxf(0, h - 1846.0)
	var y := 6.0 + minf(spare * 0.22, 90.0)

	var logo := UI.picture(UI.tex("logo"), Vector2(330, 150))
	logo.position = Vector2(375, y)
	logo.size = Vector2(330, 150)
	add_child(logo)
	var pause := UI.round_button("pause", "Pause")
	pause.position = Vector2(1080 - 104 - 26, y + 14)
	pause.pressed.connect(func(): get_parent().owner_main.open_pause())
	add_child(pause)
	y += 150 + spare * 0.12

	_board = BoardView.new(rules)
	_board.position = Vector2(0, y)
	_board.mouse_filter = MOUSE_FILTER_STOP
	_board.peeked.connect(_on_peek)
	add_child(_board)

	# name plates sit in the notches beside START
	for p in players:
		var c := Chip.new(p, rules)
		var right: bool = p.seat in [0, 1]
		var low: bool = p.seat in [0, 3]
		c.size = Vector2(440 if rules.size == 7 else 420, 82)
		c.position = Vector2(1080 - c.size.x - 14 if right else 14.0, y + (1080 - 84 if low else 2))
		add_child(c)
		_chips[p.seat] = c
	y += 1080 + 4 + spare * 0.16

	var tray := UI.picture(UI.tex("tray"), Shells.TRAY)
	tray.position = Vector2(0, y)
	tray.size = Shells.TRAY
	tray.mouse_filter = MOUSE_FILTER_STOP
	tray.gui_input.connect(_on_press)
	add_child(tray)
	_shells = Shells.new()
	_shells.position = Vector2(0, y - Shells.SKY)
	add_child(_shells)

	# a pool of shade so the number reads over pale shells
	_result_shade = UI.picture(UI.tex("glow"), Vector2.ZERO)
	_result_shade.stretch_mode = TextureRect.STRETCH_SCALE
	_result_shade.position = Vector2(290, y - 10)
	_result_shade.size = Vector2(500, 390)
	_result_shade.self_modulate = Color(0.10, 0.03, 0.0, 0.95)
	_result_shade.modulate.a = 0
	add_child(_result_shade)
	_result = UI.label("", 170, Color("ffe08a"), "head", 34)
	_result.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	_result.size = Vector2(1080, 170)
	_result.position = Vector2(0, y + 60)
	_result.pivot_offset = Vector2(540, 85)
	_result.modulate.a = 0
	_result.mouse_filter = MOUSE_FILTER_IGNORE
	add_child(_result)
	_result_note = UI.label("", 44, UI.CREAM, "bold", 16)
	_result_note.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	_result_note.size = Vector2(1080, 60)
	_result_note.position = Vector2(0, y + 222)
	_result_note.modulate.a = 0
	_result_note.mouse_filter = MOUSE_FILTER_IGNORE
	add_child(_result_note)
	y += Shells.TRAY.y

	var slot := maxf(h - y, 150.0)
	_button = UI.pill("", true, 54)
	_button.position = Vector2(140, y + minf((slot - 128) * 0.42, 90))
	_button.size = Vector2(800, 128)
	_button.button_down.connect(_press)
	_button.button_up.connect(_release)
	add_child(_button)
	_status = UI.label("", 54, UI.CREAM, "head", 18)
	_status.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	_status.position = _button.position
	_status.size = _button.size
	_status.clip_text = true
	_status.mouse_filter = MOUSE_FILTER_IGNORE
	add_child(_status)
	_button.hide()

	_banner = Control.new()
	_banner.set_anchors_preset(PRESET_FULL_RECT)
	_banner.mouse_filter = MOUSE_FILTER_IGNORE
	add_child(_banner)


## Whose arrows to draw: the person playing, or on a computer's turn the only person there is.
func _guide(s: int) -> int:
	if net:
		return _my_seat()
	if not player(s).cpu:
		return s
	for p in players:
		if not p.cpu:
			return p.seat
	return -1


## The seat this phone plays when there are several phones, or -1.
func _my_seat() -> int:
	for p in players:
		if p.get("mine", false):
			return p.seat
	return -1


## A piece is held to see its way: say what still keeps it out.
func _on_peek(_s: int, locked: bool) -> void:
	if locked:
		_note("Capture a piece first to go inside")


## A line of words above the board for a moment.
func _note(text: String) -> void:
	if is_instance_valid(_hint):
		_hint.queue_free()
	var box := PanelContainer.new()
	var st := UI.flat(Color(0.10, 0.04, 0.02, 0.92), 44, 4)
	st.set_content_margin_all(18)
	st.content_margin_left = 40
	st.content_margin_right = 40
	box.add_theme_stylebox_override("panel", st)
	box.mouse_filter = MOUSE_FILTER_IGNORE
	box.add_child(UI.label(text, 38, UI.CREAM, "bold"))
	_banner.add_child(box)
	box.size = box.get_combined_minimum_size()
	box.position = Vector2(540 - box.size.x / 2, _board.position.y - 112)
	_hint = box
	var tw := box.create_tween()
	tw.tween_interval(1.7)
	tw.tween_property(box, "modulate:a", 0.0, 0.3)
	tw.tween_callback(box.queue_free)


# --- the turn ------------------------------------------------------------

func _run() -> void:
	await get_tree().create_timer(0.35).timeout
	while is_inside_tree() and rules.winner < 0:
		var s := rules.seat()
		for k in _chips:
			_chips[k].set_active(k == s)
		_board.show_track(_guide(s))
		if not net:
			Prefs.save_game(to_save())
		var more := await _throw_and_move(s)
		if not is_inside_tree(): return
		if rules.winner < 0 and not more:
			rules.next_turn()
	if is_inside_tree():
		if not net:
			Prefs.clear_game()
		await get_tree().create_timer(0.5).timeout
		if is_inside_tree():
			_finish()


## Plays one throw. Returns true if the same side throws again.
func _throw_and_move(s: int) -> bool:
	var p := player(s)
	var faces: Array[bool] = []
	if pending:
		return await _move_from(s, pending)
	if net:
		faces = await _throw_from_net(s, p)
		if faces.is_empty(): return false
	else:
		faces = rules.throw_shells()
	if net:
		pass
	elif p.cpu:
		_say("%s is throwing" % p.name)
		await _wait(0.45)
		if not is_inside_tree(): return false
		_shells.gather(faces)
	else:
		_ask(p)
		await _go
		if not is_inside_tree(): return false
		_shells.gather(faces)
		_say("Shaking...")
		while _holding:
			await get_tree().process_frame
			if not is_inside_tree(): return false
		_say("Rolling...")
	var value := Rules.value_of(faces)
	var golden := Rules.throws_again(value)
	var bust := rules.busts(value)
	await _shells.roll(golden and not bust)
	if not is_inside_tree(): return false
	if bust:
		await _lose_turn(value, p)
		return false
	return await _move_from(s, value)


## The second half of a throw: choose a piece, move it, say what happened. True if the side throws again.
func _move_from(s: int, value: int) -> bool:
	pending = 0
	var p := player(s)
	var golden := Rules.throws_again(value)
	var opts := rules.moves(s, value)
	_show_result(value, opts)
	if opts.is_empty():
		_say(_why_not(s, value, p))
		await _wait(0.85)
		return golden
	var move := opts[0]
	if net:
		move = await _move_from_net(s, p, opts, value)
		if move.is_empty(): return false
	elif p.cpu:
		_say("%s moves %d" % [p.name, value])
		_board.offer(s, opts)
		move = rules.choose(s, opts, level)
		await _wait(0.55)
		if not is_inside_tree(): return false
	else:
		_board.offer(s, opts)
		if opts.size() > 1:
			_say("Tap a glowing piece")
			move = await _board.chosen
			if not is_inside_tree(): return false
		else:
			_say("Move %d" % value if move.from > 0 else "A piece comes in!")
			await _wait(0.50)
			if not is_inside_tree(): return false
	_board.clear_offer()
	_hide_result()
	var ev := rules.play(move, value)
	await _board.animate(ev)
	if not is_inside_tree(): return false
	for k in _chips:
		_chips[k].refresh()
	if ev.won:
		return false
	if not ev.hits.is_empty():
		await _shout("Captured!", "%s throws again" % p.name if p.name != "You" else "Throw again", UI.seat_color(ev.hits[0][0]))
	elif ev.home:
		await _shout("Home!", "%d of %d" % [rules.home_count(s), rules.pieces], UI.seat_color(s))
	elif ev.to < ev.from:
		_say("No capture yet: one more lap")
		await _wait(0.9)
	return ev.again


# --- several phones ------------------------------------------------------

## Waits for this side's throw. On our own turn the button asks the host for it.
func _throw_from_net(s: int, p: Dictionary) -> Array[bool]:
	var none: Array[bool] = []
	if p.mine:
		_ask(p)
		while _armed and not Net.has_event():
			await get_tree().process_frame
			if not is_inside_tree(): return none
		_armed = false
		if not Net.has_event():
			Net.ask_throw()
		_say("Shaking...")
	else:
		_say("Waiting for %s" % p.name)
	var m := await _next(["throw"], s)
	if m.is_empty(): return none
	if m.was != rules.stamp():
		Net.sync()
		await _forever()
		return none
	var faces: Array[bool] = []
	for f in m.faces:
		faces.append(bool(f))
	_shells.gather(faces)
	if p.mine:
		while _holding:
			await get_tree().process_frame
			if not is_inside_tree(): return none
		_say("Rolling...")
	else:
		_say("%s is throwing" % p.name)
		await get_tree().create_timer(0.35).timeout
		if not is_inside_tree(): return none
	return faces


func _move_from_net(s: int, p: Dictionary, opts: Array[Dictionary], value: int) -> Dictionary:
	_board.offer(s, opts)
	if opts.size() == 1:
		if p.mine:
			_say("Move %d" % value if opts[0].from > 0 else "A piece comes in!")
		else:
			_say("%s moves %d" % [p.name, value])
		await get_tree().create_timer(0.5).timeout
		if not is_inside_tree(): return {}
	elif p.mine:
		_say("Tap a glowing piece")
		var picked := []
		var on_pick := func(m): picked.append(m)
		_board.chosen.connect(on_pick)
		while picked.is_empty() and not Net.has_event():
			await get_tree().process_frame
			if not is_inside_tree(): return {}
		_board.chosen.disconnect(on_pick)
		if not Net.has_event():
			Net.ask_move(picked[0].piece)
			_board.clear_offer()
	else:
		_say("%s is choosing" % p.name)
	var m := await _next(["move"], s)
	if m.is_empty(): return {}
	for o in opts:
		if o.piece == int(m.piece):
			return o
	Net.sync()
	await _forever()
	return {}


## The next message for this screen. One that does not fit means we are out of step: ask for the whole game.
func _next(kinds: Array, s: int) -> Dictionary:
	while not Net.has_event():
		await get_tree().process_frame
		if not is_inside_tree(): return {}
	var m := Net.next_event()
	if m.t in kinds and int(m.s) == s:
		return m
	Net.sync()
	await _forever()
	return {}


## The host is about to send the game again, which replaces this screen.
func _forever() -> void:
	while is_inside_tree():
		await get_tree().process_frame


func _on_room() -> void:
	for p in players:
		var away: bool = not Net.is_on(p.n) and not p.mine
		if away != p.cpu:
			p.cpu = away
			if rules.winner < 0:
				_note("%s left, the computer plays" % p.name if away else "%s is back" % p.name)


func _on_link(ok: bool) -> void:
	if is_instance_valid(_link):
		_link.queue_free()
	if ok:
		return
	_link = Control.new()
	_link.size = size
	_link.mouse_filter = MOUSE_FILTER_IGNORE
	add_child(_link)
	var p := UI.panel(Vector2(50, 40))
	p.custom_minimum_size.x = 820
	_link.add_child(p)
	var col := UI.column(18)
	p.add_child(col)
	var a := UI.label("Lost the room", 60, UI.GOLD, "head")
	a.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	col.add_child(a)
	var b := UI.para("Trying to reach %s's phone again. Kavidi must stay open on it." % Net.host_name(), 38)
	b.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	col.add_child(b)
	p.position = Vector2(130, _board.position.y + 330)


## The third 4 or 8 in a row: the pieces go back to where they stood before the three throws.
func _lose_turn(value: int, p: Dictionary) -> void:
	_show_result(value, [])
	_result_note.text = ""
	_say("Three in a row: turn lost")
	Sfx.play("nope")
	Prefs.buzz(120, 0.8)
	await _wait(0.6)
	if not is_inside_tree(): return
	_board.arrange()
	for k in _chips:
		_chips[k].refresh()
	await _shout("Turn lost", "Three big throws in a row", UI.seat_color(p.seat))


func _wait(sec: float) -> void:
	await get_tree().create_timer(sec * (0.5 if Prefs.v.quick_roll else 1.0)).timeout


func _why_not(s: int, value: int, p: Dictionary) -> String:
	var waiting: int = rules.pos[s].count(0)
	if waiting + rules.home_count(s) == rules.pieces and waiting > 0 and not value in Rules.ENTRY:
		return "Only a %s brings a piece in" % Rules.entry_words()
	return "No move this time" if p.name == "You" else "%s has no move" % p.name


func _ask(p: Dictionary) -> void:
	_status.text = ""
	_button.text = "Roll shells" if p.name == "You" else "%s: roll" % p.name
	var wide := UI.font("head").get_string_size(_button.text, HORIZONTAL_ALIGNMENT_LEFT, -1, 54).x
	_button.add_theme_font_size_override("font_size", int(54 * minf(1.0, 700.0 / wide)))
	_button.show()
	_button.modulate.a = 0
	create_tween().tween_property(_button, "modulate:a", 1.0, 0.12)
	_armed = true


func _say(t: String) -> void:
	_button.hide()
	_status.text = t


func _show_result(value: int, opts: Array) -> void:
	_result.text = str(value)
	_result_note.text = {4: "Chamma! Throw again", 8: "Ashta! Throw again"}.get(value, "")
	_result.scale = Vector2.ONE * 0.4
	var tw := create_tween().set_parallel()
	tw.tween_property(_result, "modulate:a", 1.0, 0.10)
	tw.tween_property(_result_shade, "modulate:a", 1.0, 0.10)
	tw.tween_property(_result_note, "modulate:a", 1.0, 0.18)
	tw.tween_property(_result, "scale", Vector2.ONE, 0.22).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	if opts.is_empty():
		tw.chain().tween_interval(0.8)
		tw.chain().tween_callback(_hide_result)


func _hide_result() -> void:
	var tw := create_tween().set_parallel()
	tw.tween_property(_result, "modulate:a", 0.0, 0.15)
	tw.tween_property(_result_shade, "modulate:a", 0.0, 0.15)
	tw.tween_property(_result_note, "modulate:a", 0.0, 0.15)


## A big word across the board.
func _shout(word: String, note: String, color: Color) -> void:
	var box := Control.new()
	box.mouse_filter = MOUSE_FILTER_IGNORE
	box.position = Vector2(540, _board.position.y + 540)
	_banner.add_child(box)
	var a := UI.label(word, 150, UI.CREAM, "head", 40)
	a.add_theme_color_override("font_outline_color", color.darkened(0.35))
	var b := UI.label(note, 50, Color("ffe08a"), "bold", 18)
	for l in [[a, -100, 190], [b, 82, 70]]:
		l[0].horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
		l[0].position = Vector2(-540, l[1])
		l[0].size = Vector2(1080, l[2])
		box.add_child(l[0])
	box.scale = Vector2.ONE * 0.3
	var tw := create_tween()
	tw.tween_property(box, "scale", Vector2.ONE, 0.22).set_trans(Tween.TRANS_BACK).set_ease(Tween.EASE_OUT)
	tw.tween_interval(0.62)
	tw.tween_property(box, "modulate:a", 0.0, 0.2)
	await tw.finished
	box.queue_free()


# --- throwing: tap, or hold to shake and let go ---------------------------

func _on_press(e: InputEvent) -> void:
	if e is InputEventMouseButton and e.button_index == MOUSE_BUTTON_LEFT:
		if e.pressed:
			_press()
		else:
			_release()


func _press() -> void:
	if _armed:
		_armed = false
		_holding = true
		_go.emit()


func _release() -> void:
	_holding = false


func _process(delta: float) -> void:
	_quiet = maxf(0, _quiet - delta)
	if _holding and not Input.is_mouse_button_pressed(MOUSE_BUTTON_LEFT) and _quiet <= 0:
		_holding = false  # the button hides while held, so watch the finger itself
	if Prefs.v.shake_phone:
		var pull := absf(Input.get_accelerometer().length() - 9.8)
		if pull > 9.0 and _armed:
			_quiet = 0.35
			_press()
		elif pull > 5.0 and _holding:
			_quiet = 0.35


# --- the end -------------------------------------------------------------

func _finish() -> void:
	var p := player(rules.winner)
	Sfx.play("win")
	Prefs.buzz(300, 1.0)
	var dim := ColorRect.new()
	dim.color = Color(0.05, 0.02, 0.01, 0.0)
	dim.position = Vector2(-2000, -2000)
	dim.size = Vector2(6000, 8000)
	dim.mouse_filter = MOUSE_FILTER_STOP
	_banner.add_child(dim)
	create_tween().tween_property(dim, "color:a", 0.74, 0.4)
	for i in 3:
		var c := CPUParticles2D.new()
		c.position = Vector2(200 + i * 340, -60)
		c.amount = 46
		c.lifetime = 4.5
		c.preprocess = 0.4
		c.direction = Vector2.DOWN
		c.spread = 50
		c.gravity = Vector2(0, 190)
		c.initial_velocity_min = 90
		c.initial_velocity_max = 320
		c.angular_velocity_min = -200
		c.angular_velocity_max = 200
		c.texture = UI.tex("petal")
		c.scale_amount_min = 0.4
		c.scale_amount_max = 0.9
		c.color = [Color("ffb52e"), Color("ff7f27"), Color("ffd96b")][i]
		_banner.add_child(c)
	var col := UI.column(26)
	col.alignment = BoxContainer.ALIGNMENT_CENTER
	col.position = Vector2(90, 0)
	col.size = Vector2(900, size.y)
	_banner.add_child(col)
	var cup := UI.picture(UI.tex("trophy"), Vector2(620, 600))
	cup.size_flags_horizontal = SIZE_SHRINK_CENTER
	col.add_child(cup)
	var t := UI.label("You win!" if p.name == "You" else "%s wins!" % p.name, 110, Color("ffe08a"), "head", 26)
	t.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
	t.autowrap_mode = TextServer.AUTOWRAP_WORD_SMART
	col.add_child(t)
	var board := players.duplicate()
	board.sort_custom(func(a, b): return _progress(a.seat) > _progress(b.seat))
	for q in board:
		var n := rules.home_count(q.seat)
		var l := UI.label("%s   %d of %d home" % [q.name, n, rules.pieces], 42, UI.CREAM, "body", 10)
		l.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
		l.clip_text = true
		col.add_child(l)
	col.add_child(Control.new())
	if net and not Net.hosting:
		var w := UI.label("%s can start the next game" % Net.host_name(), 40, UI.CREAM, "bold", 10)
		w.horizontal_alignment = HORIZONTAL_ALIGNMENT_CENTER
		w.clip_text = true
		col.add_child(w)
	else:
		var more := UI.pill("Play again")
		more.pressed.connect(func(): again.emit())
		col.add_child(more)
	var menu := UI.pill("Back to the room" if net else "Main menu", false)
	menu.pressed.connect(func(): left.emit())
	col.add_child(menu)
	col.modulate.a = 0
	create_tween().tween_property(col, "modulate:a", 1.0, 0.5)


func _progress(s: int) -> int:
	var n := 0
	for st in rules.pos[s]:
		n += st
	return n


## A name with its piece colour and one pip per piece brought HOME.
class Chip extends Control:
	var _p: Dictionary
	var _rules: Rules
	var _on := false
	var _t := 0.0

	func _init(p: Dictionary, r: Rules) -> void:
		_p = p
		_rules = r
		mouse_filter = MOUSE_FILTER_IGNORE

	func _ready() -> void:
		var right: bool = _p.seat in [0, 1]
		var name_label := UI.label(_p.name, 32, UI.INK, "bold")
		name_label.position = Vector2(26 if right else 92, 0)
		name_label.size = Vector2(size.x - 118 - 26 * _rules.pieces - 16, size.y)
		name_label.text_overrun_behavior = TextServer.OVERRUN_TRIM_ELLIPSIS
		add_child(name_label)
		var pic := UI.picture(UI.piece_tex(_p.seat), Vector2(92, 92))
		pic.size = Vector2(92, 92)
		pic.position = Vector2(size.x - 92 if right else 0.0, -5)
		add_child(pic)

	func set_active(on: bool) -> void:
		_on = on
		queue_redraw()

	func refresh() -> void:
		queue_redraw()

	func _process(delta: float) -> void:
		if _on:
			_t += delta
			queue_redraw()

	func _draw() -> void:
		var col: Color = UI.seat_color(_p.seat)
		var r := Rect2(Vector2(8, 5), size - Vector2(16, 10))
		if _on:
			var beat := 0.5 + 0.5 * sin(_t * 4.5)
			for k in 3:
				draw_style_box(UI.flat(Color(1, 0.80, 0.30, 0.16 + 0.12 * beat), 48), r.grow(5 + k * 5))
		draw_style_box(UI.flat(UI.CREAM if _on else Color("d9c8a4"), 36, 5, col), r)
		var right: bool = _p.seat in [0, 1]
		var home := _rules.home_count(_p.seat)
		for i in _rules.pieces:
			var x := size.x - 112 - i * 26 if right else size.x - 36 - i * 26
			var at := Vector2(x, size.y / 2)
			draw_circle(at, 10, col.darkened(0.2), true, -1, true)
			draw_circle(at, 7.5, col if _rules.pieces - i <= home else Color("fff6df"), true, -1, true)
