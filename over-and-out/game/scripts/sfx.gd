class_name Sfx
extends Node
var _pool: Array[AudioStreamPlayer] = []
var _bed: AudioStreamPlayer
var on := true
var lift := 0.0               # how worked up the crowd is, 0..1

func _ready() -> void:
	for i in 10:
		var p := AudioStreamPlayer.new(); add_child(p); _pool.append(p)
	_bed = AudioStreamPlayer.new(); add_child(_bed)
	var s: AudioStreamWAV = load("res://sound/murmur.wav")
	s.loop_mode = AudioStreamWAV.LOOP_FORWARD; s.loop_begin = 0; s.loop_end = int(s.get_length() * s.mix_rate)
	_bed.stream = s; _bed.volume_db = -17.0; _bed.play()

func hit(name: String, db := 0.0, pitch := 1.0) -> void:
	if not on: return
	for p in _pool:
		if not p.playing:
			p.stream = load("res://sound/%s.wav" % name); p.volume_db = db; p.pitch_scale = pitch; p.play(); return

func set_on(v: bool) -> void:
	on = v; _bed.stream_paused = not v

func _process(dt: float) -> void:
	lift = move_toward(lift, 0.0, dt * 0.22); _bed.volume_db = lerpf(_bed.volume_db, -18.0 + lift * 9.0, minf(1.0, dt * 3.0)); _bed.pitch_scale = 1.0 + lift * 0.05

func buzz(ms: int) -> void:
	if on: Input.vibrate_handheld(ms)
