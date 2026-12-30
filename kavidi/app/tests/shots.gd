extends Node
## Takes pictures of every screen at one window size, and checks nothing is clipped or off screen.
##   xvfb-run godot --path app --rendering-driver opengl3 --resolution 540x1200 res://tests/shots.tscn -- --nosplash OUT_DIR [names]

var out := ""
var main: Control
var bad := 0


func _ready() -> void:
	var args := OS.get_cmdline_user_args()
	out = args[1]
	var only: PackedStringArray = args[2].split(",") if args.size() > 2 else PackedStringArray()
	DirAccess.make_dir_recursive_absolute(out)
	Prefs.clear_game()
	Prefs.v.background = "backwaters"
	main = load("res://main.tscn").instantiate()
	add_child(main)
	await _settle()
	for n in ["title", "setup", "friends", "together", "join", "joining", "room", "guest", "lost", "left", "settings", "howto", "pause", "game", "way", "game5", "way5", "crowd", "win"]:
		if only.size() and not n in only:
			continue
		await call("_go_" + n)
		await _settle()
		_check(n)
		get_viewport().get_texture().get_image().save_png("%s/%s.png" % [out, n])
		main.close_over()
	print("SHOTS ", get_viewport().get_visible_rect().size, " ", "OK" if bad == 0 else "%d PROBLEMS" % bad)
	Prefs.clear_game()
	get_tree().quit(1 if bad else 0)


func _settle() -> void:
	for i in 8:
		await get_tree().process_frame


func _go_title() -> void: main.show_title()
func _go_setup() -> void:
	main._setup_cpu = true
	main.show_setup()
func _go_friends() -> void:
	main._setup_cpu = false
	Prefs.v.players_friends = 4
	Prefs.v.names = ["Wwwwwwwwwwwwww", "Lakshmi", "Muhammed Ashiq", "Jo"]
	main.show_setup()
func _go_together() -> void:
	Net.leave()
	Prefs.v.nick = "Lakshmi"
	main.show_together()
func _go_join() -> void:
	main.show_join()
	Net.nearby = {"a": {"name": "Wwwwwwwwwwwwww", "count": 3, "playing": false, "at": 1 << 40}, "b": {"name": "Jo", "count": 2, "playing": true, "at": 1 << 40}}
	main._fill_nearby()
func _go_joining() -> void:
	main.show_join()
	main._join("127.0.0.9")


func _crowd_room() -> void:
	Net.leave()
	Net.test_address = "10.200.33.44"
	Prefs.v.nick = "Wwwwwwwwwwwwww"
	Net.server = "ws://127.0.0.1:9"
	Net.host()
	Net.code = "HBQFM"
	Net.online = true
	for m in [["Lakshmi", "blue"], ["Muhammed Ashi", "green"], ["Jo", "purple"]]:
		Net.members.append({"n": Net.members.size(), "name": m[0], "color": m[1], "on": true})
func _go_room() -> void:
	_crowd_room()
	main.show_room()
func _go_guest() -> void:
	_crowd_room()
	Net.hosting = false
	Net.me = 2
	main.show_room()
	await _settle()
	Net.hosting = true


func _go_lost() -> void:
	_crowd_room()
	Net.start()
	await get_tree().create_timer(0.6).timeout
	main._screen._on_link(false)
func _go_left() -> void:
	_crowd_room()
	Net.start()
	await get_tree().create_timer(0.6).timeout
	Net.members[2].on = false
	Net.room_changed.emit()
	await get_tree().create_timer(0.2).timeout


func _go_settings() -> void: main.show_settings()
func _go_howto() -> void:
	Net.leave()
	main.show_howto()


func _game(places: Array, turn := 0, side := 7) -> Rules:
	var r := Rules.from_save({"places": places, "caps": [true, true, true, true].slice(0, places.size()), "turn": turn, "size": side})
	var names := ["Wwwwwwwwwwwwww", "Lakshmi", "Muhammed Ashiq", "Jo"]
	var list := []
	for i in places.size():
		list.append({"seat": r.seats[i], "name": names[i], "cpu": false,
			"color": (["black", "purple", "green", "red"] if side == 5 else Prefs.COLORS)[i]})
	main._open_game(r, list, 1)
	return r


func _go_pause() -> void:
	_game([[0, 0, 12, 49], [0, 0, 0, 5]])
	await _settle()
	main.open_pause()


func _go_game() -> void:
	var r := _game([[0, 0, 12, 16], [0, 3, 3, 20], [30, 44, 49, 49], [0, 8, 28, 49]])
	await get_tree().create_timer(0.6).timeout
	main._screen._board.offer(0, r.moves(0, 4))
	main._screen._show_result(4, [1])
	await get_tree().create_timer(0.5).timeout


## A piece being pressed, to see its way HOME.
func _press(at: Vector2) -> void:
	var e := InputEventMouseButton.new()
	e.button_index = MOUSE_BUTTON_LEFT
	e.pressed = true
	e.position = at
	main._screen._board._gui_input(e)
	await get_tree().create_timer(0.35).timeout


func _go_way() -> void:
	var r := _game([[0, 0, 12, 16], [0, 3, 3, 20], [30, 44, 49, 49], [0, 8, 28, 49]])
	r.captured_once[1] = false
	await get_tree().create_timer(0.6).timeout
	await _press(main._screen._board.centre(r.cell(1, 3)))


func _go_game5() -> void:
	_game([[0, 0, 0, 6], [0, 3, 3, 14], [18, 20, 25, 25], [0, 0, 12, 25]], 0, 5)
	await get_tree().create_timer(0.8).timeout


func _go_way5() -> void:
	var r := _game([[0, 0, 0, 6], [0, 3, 3, 14], [18, 20, 25, 25], [0, 0, 12, 25]], 0, 5)
	await get_tree().create_timer(0.6).timeout
	main._screen._board.offer(0, r.moves(0, 4))
	await _press(main._screen._board.centre(r.cell(0, 6)))


## Everybody on one crossed square, with stacks: the busiest a square can get.
func _go_crowd() -> void:
	_game([[13, 13, 13, 0], [7, 7, 1, 0], [1, 1, 1, 49], [19, 49, 49, 49]])
	await get_tree().create_timer(0.6).timeout


func _go_win() -> void:
	var r := _game([[49, 49, 49, 49], [0, 3, 3, 20], [30, 44, 49, 49], [0, 8, 28, 49]])
	r.winner = 0
	main._screen._finish()
	await get_tree().create_timer(1.3).timeout


func _check(n: String) -> void:
	var view := get_viewport().get_visible_rect().grow(1.5)
	for c in _all(main):
		if not c is Control or not c.is_visible_in_tree():
			continue
		var inside_scroll := false
		var p: Node = c.get_parent()
		while p:
			inside_scroll = inside_scroll or p is ScrollContainer
			p = p.get_parent()
		var r: Rect2 = c.get_global_rect()
		if c is Button or c is Label:
			if r.position.x < view.position.x or r.end.x > view.end.x or (not inside_scroll and (r.position.y < view.position.y or r.end.y > view.end.y)):
				_bad(n, c, "is off the screen %s" % r)
		if c is Label and c.text and c.autowrap_mode == TextServer.AUTOWRAP_OFF:
			var f: Font = c.get_theme_font("font")
			var w := f.get_string_size(c.text, HORIZONTAL_ALIGNMENT_LEFT, -1, c.get_theme_font_size("font_size")).x
			if w > c.size.x + 1 and c.text_overrun_behavior == TextServer.OVERRUN_NO_TRIMMING:
				_bad(n, c, "text is cut: '%s'" % c.text)
		if c is Label and c.autowrap_mode != TextServer.AUTOWRAP_OFF and c.get_visible_line_count() < c.get_line_count():
			_bad(n, c, "lines are cut: '%s'" % c.text.left(40))
		if c is Button and c.text:
			var f2: Font = c.get_theme_font("font")
			var w2 := f2.get_string_size(c.text, HORIZONTAL_ALIGNMENT_LEFT, -1, c.get_theme_font_size("font_size")).x
			var room: float = c.size.x - c.get_theme_stylebox("normal").get_minimum_size().x - (110 if c.icon else 0)
			if w2 > room + 1:
				_bad(n, c, "button text is cut: '%s' %d > %d" % [c.text, w2, room])


func _bad(n: String, c: Node, what: String) -> void:
	bad += 1
	printerr("PROBLEM on ", n, ": ", c.get_class(), " ", what)


func _all(n: Node) -> Array:
	var o := [n]
	for c in n.get_children():
		o.append_array(_all(c))
	return o
