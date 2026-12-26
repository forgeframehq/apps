extends Node
## Plays whole games through the real screens with real taps, and checks pieces stand where the rules say.
##   godot --headless --fixed-fps 30 --path app res://tests/play.tscn -- --nosplash PLAYERS BOARD GAMES [cpu|friends|blitz]
## With a folder as the last word (needs a display) it also films the throws and moves into it.

var main: Control
var taps := 0
var throws := 0
var hits := 0
var bad := 0
var busts := 0
var film := ""
var _n := 0
var _last := 0.0
var _left := 0


func _ready() -> void:
	var a := OS.get_cmdline_user_args()
	Prefs.clear_game()
	Prefs.v.quick_roll = false
	Prefs.v.players_friends = int(a[1])
	Prefs.v.players_cpu = int(a[1])
	Prefs.v.board_size = int(a[2])
	Prefs.v.blitz = a.size() > 4 and a[4] == "blitz"
	Prefs.v.sound = false
	if a.size() > 5:
		film = a[5]
		Prefs.v.board = "marble"
		Prefs.v.pieces = "coin"
		Prefs.v.background = "fields"
		DirAccess.make_dir_recursive_absolute(film)
	main = load("res://main.tscn").instantiate()
	add_child(main)
	main._setup_cpu = a.size() > 4 and a[4] == "cpu"
	# everyone picks a colour, a taken one too: it swaps, and no two are ever the same
	for key in UI.COLORS:
		for i in 4:
			Prefs.pick_color(i, key)
			assert(Prefs.v.colors[i] == key and Prefs.v.colors.all(func(c): return Prefs.v.colors.count(c) == 1))
	main.show_setup()
	await get_tree().process_frame
	for g in int(a[3]):
		_left = g
		if g == 0: main._start()
		else: main._screen.again.emit()
		await get_tree().process_frame
		await get_tree().process_frame
		await _play()
	if busts == 0 and not main._setup_cpu and throws >= 40:
		bad += 1
		printerr("Three big throws in a row did not lose the turn")
	print("PLAY ", a, " lost turns ", busts, " taps ", taps, " captures ", hits, " ", "OK" if bad == 0 else "%d PROBLEMS" % bad)
	Prefs.clear_game()
	get_tree().quit(1 if bad else 0)


func _play() -> void:
	var g: GameScreen = main._screen
	var idle := 0
	var restarted := false
	var before := ""
	var lost := false
	while g.rules.winner < 0:
		await get_tree().process_frame
		_snap()
		idle += 1
		if idle > 1500:
			bad += 1
			printerr("STUCK armed=", g._armed, " options=", g._board._options, " status=", g._status.text, " pos=", g.rules.pos)
			return
		if str(g.rules.pos) != before:
			before = str(g.rules.pos)
			idle = 0
		if g._status.text.begins_with("Three in a row"):
			busts += int(not lost)
			lost = true
		else:
			lost = false
		if g._armed:
			idle = 0
			_check(g)
			# leave and come back once, in the middle of a game
			if not restarted and throws > 25:
				restarted = true
				var was := str(g.rules.pos)
				main.show_title()
				await get_tree().process_frame
				main._resume(Prefs.load_game())
				await get_tree().process_frame
				g = main._screen
				if str(g.rules.pos) != was:
					bad += 1
					printerr("RESUME changed ", was, " to ", g.rules.pos)
				continue
			throws += 1
			if throws == 40:
				g.rules.rng.seed = _lucky(g.rules)     # the next turn throws three 4s or 8s in a row
			await _tap(g._button.get_global_rect().get_center(), 1 if throws % 3 else 25)
		elif g._board._options.size() > 1 and not g.player(g.rules.seat()).cpu:
			for i in 6:
				await get_tree().process_frame
				_snap()
			var m: Dictionary = g._board._options.pick_random()
			hits += int(not m.hits.is_empty())
			var c := g._board.centre(g.rules.cell(g.rules.seat(), m.to if randf() < 0.5 else m.from))
			await _tap(g._board.get_global_transform() * c, 1)
			for i in 3: await get_tree().process_frame
			if not g._board._options.is_empty():
				bad += 1
				printerr("TAP did nothing on ", m)
	for i in 60:
		await get_tree().process_frame
		_snap()


func _lucky(r: Rules) -> int:
	var old := r.rng
	r.rng = RandomNumberGenerator.new()
	var found := -1
	while found < 0:
		var s := randi()
		r.rng.seed = s
		if range(3).all(func(_i): return Rules.throws_again(Rules.value_of(r.throw_shells()))):
			found = s
	r.rng = old
	return found


func _check(g: GameScreen) -> void:
	for s in g.rules.seats:
		for p in g.rules.pieces:
			var t = g._board._tokens[s][p]
			var want := g._board.centre(g.rules.cell(s, g.rules.pos[s][p]))
			if t.position.distance_to(want) > BoardView.CELL * 0.5 or absf(t.scale.x - t._base * BoardView.K) > 0.01 or t._pic.rotation != 0.0:
				bad += 1
				printerr("PIECE ", s, ".", p, " at ", t.position, " wants ", want, " scale ", t.scale)
	# the shells must show (the mouth is on the model's underside) the count that was thrown
	var up := 0
	for i in 4:
		if g._shells._faces.size() == 4 and g._shells._pose[i].basis.y.y < -0.55:
			up += 1
	if g._shells._faces.size() == 4 and up != g._shells._faces.count(true):
		bad += 1
		printerr("SHELLS show ", up, " mouths, thrown ", g._shells._faces.count(true))


func _tap(at: Vector2, frames: int) -> void:
	taps += 1
	for down in [true, false]:
		var e := InputEventMouseButton.new()
		e.button_index = MOUSE_BUTTON_LEFT
		e.pressed = down
		e.button_mask = MOUSE_BUTTON_MASK_LEFT if down else 0
		e.position = get_viewport().get_final_transform() * at
		e.global_position = e.position
		Input.parse_input_event(e)
		for i in frames:
			await get_tree().process_frame
			_snap()


func _snap() -> void:
	if film == "": return
	_n += 1
	if _n % 3 == 0:
		get_viewport().get_texture().get_image().save_jpg("%s/%05d.jpg" % [film, _n / 3])
	if _n > int(OS.get_environment("FILM_FRAMES") if OS.has_environment("FILM_FRAMES") else "1500"):
		print("FILMED")
		get_tree().quit()
