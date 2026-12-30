extends Node
## Plays the sounds in assets/sfx. A name with several takes (wood_0, wood_1...) picks one.

var _takes := {}
var _pool: Array[AudioStreamPlayer] = []
var _next := 0
var _rattle: AudioStreamPlayer


func _ready() -> void:
	for n in ["wood_0", "wood_1", "wood_2", "wood_3", "shell_0", "shell_1", "shell_2", "step_0", "step_1", "step_2",
			"whoosh", "enter", "capture", "home", "golden", "win", "tap", "nope"]:
		var base: String = n.rstrip("0123456789").rstrip("_")
		_takes.get_or_add(base, []).append(load("res://assets/sfx/%s.ogg" % n))
	for i in 14:
		var p := AudioStreamPlayer.new()
		add_child(p)
		_pool.append(p)
	_rattle = AudioStreamPlayer.new()
	var loop: AudioStreamOggVorbis = load("res://assets/sfx/rattle.ogg").duplicate()
	loop.loop = true
	_rattle.stream = loop
	_rattle.volume_db = -6
	add_child(_rattle)


func play(n: String, db := 0.0, pitch := 1.0) -> void:
	if not Prefs.v.sound:
		return
	var p := _pool[_next]
	_next = (_next + 1) % _pool.size()
	p.stream = _takes[n].pick_random()
	p.volume_db = db
	p.pitch_scale = pitch
	p.play()


func rattle(on: bool) -> void:
	if on and Prefs.v.sound:
		if not _rattle.playing:
			_rattle.play()
	else:
		_rattle.stop()
