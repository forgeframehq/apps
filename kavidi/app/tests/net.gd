extends Node
## Several phones playing one game through the real screens. Each copy of this scene is one phone:
##   godot --headless --path app res://tests/net.tscn -- --nosplash host COUNT BOARD [blitz] [online]
##   godot ... -- --nosplash join ADDRESS|CODE NAME [drop]      drop: loses its line twice and comes back
## tests/net.sh starts a host and its guests and compares what they saw.

var main: Control
var bad := 0
var throws := 0
var games := 0
var drops := 0
var a: PackedStringArray


func _ready() -> void:
	a = OS.get_cmdline_user_args()
	_codes()
	Engine.max_fps = 360          # twelve times as fast as life
	Engine.time_scale = 12.0
	Prefs.v.sound = false
	Prefs.v.quick_roll = true
	main = load("res://main.tscn").instantiate()
	add_child(main)
	await get_tree().process_frame
	main.show_together()
	if a[1] == "host":
		Prefs.v.nick = "Host"
		Prefs.v.board_size = int(a[3])
		Prefs.v.blitz = a.has("blitz")
		Net.test_address = "192.168.1.5"
		if a.has("online"):
			Net.server = "ws://127.0.0.1:8787"
		else:
			Net.server = "ws://127.0.0.1:9"
		Net.host()
		main.show_room()
		while Net.code == "":
			await get_tree().process_frame
		print("CODE ", Net.code, " ", Net.wifi_address())
		while Net.members.size() < int(a[2]):
			await get_tree().process_frame
		await _frames(20)
		main._screen.get_child(-1).pressed.emit()      # Start Game
	else:
		Prefs.v.nick = a[3]
		Net.server = "ws://127.0.0.1:8787"
		main.show_join()
		main._join(a[2] if "." in a[2] else Net.address_of(a[2]))
	while main._name != "game":
		await get_tree().process_frame
		if main._name == "join" and not Net.in_room:
			_fail("not let in")
			return _end()
	await _play()
	if a[1] == "host":      # and once more from the winner's page
		await _frames(150)
		main._screen.again.emit()
	else:
		var old = main._screen
		while main._screen == old and Net.in_room:
			await get_tree().process_frame
	await _frames(5)
	await _play()
	await _frames(60)
	_end()


func _end() -> void:
	print("NET ", a[1], " ", " ".join(a.slice(2)), " games ", games, " throws ", throws, " drops ", drops, " ", "OK" if bad == 0 else "%d PROBLEMS" % bad)
	get_tree().quit(1 if bad else 0)


func _fail(t: String) -> void:
	bad += 1
	printerr("PROBLEM ", " ".join(a), " ", t)


func _frames(n: int) -> void:
	for i in n:
		await get_tree().process_frame


func _play() -> void:
	var idle := 0
	var before := ""
	var limit := Time.get_ticks_msec() + 240000
	while true:
		await get_tree().process_frame
		var g := main._screen as GameScreen
		if g == null:
			return _fail("thrown out of the game: " + main._name)
		if g.rules.winner >= 0:
			break
		if g.rules.stamp() != before:
			before = g.rules.stamp()
			idle = 0
		idle += 1
		if idle > 60000 or Time.get_ticks_msec() > limit:
			return _fail("STUCK status=%s armed=%s options=%s queue=%s" % [g._status.text, g._armed, g._board._options, Net._queue])
		if g._armed:
			throws += 1
			if a.has("drop") and throws in [4, 9] and Net._ws:
				drops += 1
				Net._ws.close(-1)             # as if the Wi-Fi went away for a moment
				Net._ws = WebSocketPeer.new()
				await _frames(3)
				continue
			if a.has("online") and throws in [6, 20]:
				drops += 1
				Net._relay.close(-1)          # the room's own line to the server goes too; the guests must not notice much
			g._press()
			g._release()
		elif g._board._options.size() > 1 and g.player(g.rules.seat()).get("mine", false):
			var m: Dictionary = g._board._options.pick_random()
			await _frames(4)
			g._board.chosen.emit(m)
			await _frames(4)
	games += 1
	var g2 := main._screen as GameScreen
	print("END ", games, " winner ", g2.rules.winner, " ", JSON.stringify(g2.rules.seats.map(func(s): return g2.rules.pos[s])))


## Every home address must come back out of its code.
func _codes() -> void:
	for i in 4000:
		var ip: String = ["192.168.%d.%d", "10.9.%d.%d", "172.20.%d.%d"][i % 3] % [randi() % 256, randi() % 256]
		if Net.address_of(Net.code_for(ip).to_lower() + " ") != ip:
			return _fail("code of " + ip)
	if Net.code_for("8.8.8.8") != "" or Net.address_of("AEIO") != "" or Net.address_of("") != "":
		_fail("made a code of nonsense")
