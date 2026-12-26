class_name BoardView
extends Control
## Draws the board and the pieces, shows where a throw can go, and animates what happened.

signal chosen(move: Dictionary)

const SIDE := 1080.0
const CELL := SIDE / 9.5

var rules: Rules
var _tokens := {}                 # seat -> [Token]
var _options: Array[Dictionary] = []
var _marks: Marks
var _layer: Node2D
var _fx: Node2D
var _shake := 0.0


func _init(r: Rules) -> void:
	rules = r


func _ready() -> void:
	size = Vector2(SIDE, SIDE)
	custom_minimum_size = size
	var pic := UI.picture(UI.tex("board_" + Prefs.v.board), size)
	pic.size = size
	add_child(pic)
	_marks = Marks.new()
	add_child(_marks)
	_layer = Node2D.new()
	_layer.y_sort_enabled = true
	add_child(_layer)
	_fx = Node2D.new()
	add_child(_fx)
	for s in rules.seats:
		_tokens[s] = []
		for p in rules.pieces:
			var t := Token.new(s)
			_layer.add_child(t)
			_tokens[s].append(t)
	arrange(false)


static func centre(c: Vector2i) -> Vector2:
	return Vector2(SIDE, SIDE) / 2 + Vector2(c - Vector2i(3, 3)) * CELL


## Puts every piece where the rules say. A side's pieces on one square stack up with a count;
## different sides share a crossed square corner by corner.
func arrange(smooth := true, skip: Array = []) -> void:
	var on := {}     # square -> {seat: [Token]}
	for s in rules.seats:
		for p in rules.pieces:
			var c := Rules.cell(s, rules.pos[s][p])
			on.get_or_add(c, {}).get_or_add(s, []).append(_tokens[s][p])
	for c in on:
		var sides: Array = on[c].keys()
		for n in sides.size():
			var stack: Array = on[c][sides[n]]
			var mid := centre(c)
			var scale_to := 1.0
			if sides.size() > 1:
				scale_to = 0.62
				var spots := [Vector2(-1, -1), Vector2(1, 1), Vector2(1, -1), Vector2(-1, 1)]
				mid += spots[n] * CELL * 0.225
			var waiting: bool = c.x < 0 or c.y < 0 or c.x > 6 or c.y > 6
			for k in stack.size():
				var t: Token = stack[k]
				var at := mid
				var sc := scale_to
				if waiting and stack.size() > 1:
					# START: laid out side by side, so you can count who is still waiting
					var grid := [Vector2(-1, -1), Vector2(1, -1), Vector2(-1, 1), Vector2(1, 1)]
					at += grid[k] * CELL * (0.21) if stack.size() > 2 else Vector2(k * 2 - 1, 0) * CELL * 0.21
					sc = 0.56
				else:
					at += Vector2(0, -k * CELL * 0.085 * scale_to)
				t.lift = k
				t.set_count(stack.size() if k == stack.size() - 1 and not waiting else 1)
				if not t in skip:
					t.go(at, sc, smooth)


# --- choosing ------------------------------------------------------------

func offer(s: int, options: Array[Dictionary]) -> void:
	_options = options
	_marks.show_moves(s, options)
	for m in options:
		for p in rules.pieces:
			if rules.pos[s][p] == m.from:
				_tokens[s][p].set_ready(true)
		_tokens[s][m.piece].z_index = 5


func clear_offer() -> void:
	_options = []
	_marks.clear()
	for s in _tokens:
		for t in _tokens[s]:
			t.set_ready(false)
			t.z_index = 0


func _gui_input(e: InputEvent) -> void:
	if not (e is InputEventMouseButton and e.pressed and e.button_index == MOUSE_BUTTON_LEFT) or _options.is_empty():
		return
	accept_event()
	var s := rules.seat()
	var best := {}
	var near := CELL * 0.72
	for m in _options:
		# tap the piece itself, or the square it can go to; the piece wins a tie
		for spot in [[centre(Rules.cell(s, m.from)), 0.0], [centre(Rules.cell(s, m.to)), 4.0]]:
			var d: float = e.position.distance_to(spot[0]) + spot[1]
			if d < near:
				near = d
				best = m
	if best.is_empty():
		Sfx.play("nope", -8)
		return
	chosen.emit(best)


# --- what happened -------------------------------------------------------

func animate(ev: Dictionary) -> void:
	var t: Token = _tokens[ev.seat][ev.piece]
	t.z_index = 20
	t.set_count(1)
	var moving := [t]
	for h in ev.hits:
		moving.append(_tokens[h[0]][h[1]])
	arrange(true, moving)
	var pace := 0.17 if ev.steps.size() <= 4 else 0.13
	if ev.from == 0:
		Sfx.play("enter")
	for st in ev.steps:
		var last: bool = st == ev.steps.back()
		var big: bool = last and not ev.hits.is_empty()
		await t.hop(centre(Rules.cell(ev.seat, st)), 0.30 if big else pace, 1.0, 1.9 if big else 1.0)
		if not is_inside_tree(): return
		Sfx.play("step", -3)
	if not ev.hits.is_empty():
		await _capture(ev)
		if not is_inside_tree(): return
	elif ev.home:
		Sfx.play("home")
		Prefs.buzz(60, 0.7)
		_burst(centre(Vector2i(3, 3)), UI.SEAT_COLORS[ev.seat], 40)
		_burst(centre(Vector2i(3, 3)), UI.GOLD, 40)
		_ring(centre(Vector2i(3, 3)), UI.GOLD)
	t.z_index = 0
	arrange()
	await get_tree().create_timer(0.16).timeout


func _capture(ev: Dictionary) -> void:
	var at := centre(Rules.cell(ev.seat, ev.to))
	var color: Color = UI.SEAT_COLORS[ev.hits[0][0]]
	Sfx.play("capture", 2)
	Prefs.buzz(140, 1.0)
	_shake = 1.0
	_burst(at, color, 60)
	_burst(at, UI.GOLD, 30)
	_ring(at, UI.GOLD)
	_ring(at, color, 0.09)
	var flights := []
	for h in ev.hits:
		var v: Token = _tokens[h[0]][h[1]]
		v.z_index = 30
		v.set_count(1)
		flights.append(v)
	await get_tree().create_timer(0.10).timeout
	if not is_inside_tree(): return
	for k in flights.size():
		var v: Token = flights[k]
		v.tumble(centre(Rules.cell(ev.hits[k][0], 0)))
	await get_tree().create_timer(0.72).timeout
	if not is_inside_tree(): return
	Sfx.play("wood", -4)
	for v in flights:
		v.z_index = 0


func _burst(at: Vector2, color: Color, n: int) -> void:
	var p := CPUParticles2D.new()
	p.position = at
	p.one_shot = true
	p.explosiveness = 1.0
	p.amount = n
	p.lifetime = 0.8
	p.spread = 180
	p.gravity = Vector2(0, 900)
	p.initial_velocity_min = 140
	p.initial_velocity_max = 640
	p.texture = UI.tex("glow")
	p.scale_amount_min = 0.05
	p.scale_amount_max = 0.17
	p.color = color.lightened(0.25)
	_fx.add_child(p)
	p.emitting = true
	p.finished.connect(p.queue_free)


func _ring(at: Vector2, color: Color, wait := 0.0) -> void:
	var r := Ring.new()
	r.position = at
	r.color = color
	_fx.add_child(r)
	var tw := r.create_tween()
	tw.tween_interval(wait)
	tw.tween_property(r, "t", 1.0, 0.5).set_ease(Tween.EASE_OUT).set_trans(Tween.TRANS_CUBIC)
	tw.tween_callback(r.queue_free)


func _process(delta: float) -> void:
	if _shake > 0:
		_shake = maxf(0, _shake - delta * 3.2)
		var a := _shake * _shake * 16.0
		_layer.position = Vector2(randf_range(-a, a), randf_range(-a, a))
		_marks.position = _layer.position


class Ring extends Node2D:
	var color := Color.WHITE
	var t := 0.0:
		set(v):
			t = v
			queue_redraw()

	func _draw() -> void:
		draw_arc(Vector2.ZERO, 30 + t * CELL * 1.6, 0, TAU, 64, Color(color, 1 - t), 16 * (1 - t) + 1, true)


## Lit squares: where the throw can take you, and a trail of dots to show the way.
class Marks extends Node2D:
	var _seat := 0
	var _moves: Array[Dictionary] = []
	var _t := 0.0

	func show_moves(s: int, m: Array[Dictionary]) -> void:
		_seat = s
		_moves = m
		_t = 0
		queue_redraw()

	func clear() -> void:
		_moves = []
		queue_redraw()

	func _process(delta: float) -> void:
		if not _moves.is_empty():
			_t += delta
			queue_redraw()

	func _draw() -> void:
		var beat := 0.5 + 0.5 * sin(_t * 5.0)
		var r := CELL * 0.465
		for m in _moves:
			var hit: bool = not m.hits.is_empty()
			var col := Color("ff5a3c") if hit else Color("ffbe2e")
			var at := BoardView.centre(Rules.cell(_seat, m.to))
			var box := Rect2(at - Vector2(r, r), Vector2(r, r) * 2)
			# a dark edge first, so the light shows on pale marble as well as on teak
			draw_style_box(UI.flat(Color(0.35, 0.13, 0.0, 0.0), 15, 5, Color(0.35, 0.13, 0.0, 0.8)), box.grow(4))
			draw_style_box(UI.flat(Color(col, 0.45 + 0.22 * beat), 12, 7, Color(col.lightened(0.3), 0.85 + 0.15 * beat)), box)
			var steps: Array[int] = []
			var i: int = m.from
			while i != m.to:
				i = 1 if (m.from == 0 or (i == Rules.OUTER_END and m.to < m.from)) else i + 1
				steps.append(i)
			for k in steps.size() - 1:
				var p := BoardView.centre(Rules.cell(_seat, steps[k]))
				var lit := 0.5 + 0.5 * sin(_t * 7.0 - k * 1.1)
				draw_circle(p, 13, Color(0.25, 0.10, 0.02, 0.55), true, -1, true)
				draw_circle(p, 9 + lit * 2, Color(col.lightened(0.2), 0.75 + 0.25 * lit), true, -1, true)
			if hit:
				# crossed swords would be shouty; a target ring says "you can take this"
				draw_arc(at, r * (0.80 + 0.08 * beat), 0, TAU, 48, col.lightened(0.45), 7, true)


class Token extends Node2D:
	var lift := 0
	var _seat: int
	var _pic: Sprite2D
	var _shadow: Sprite2D
	var _glow: Sprite2D
	var _badge: Badge
	var _ready_now := false
	var _t := randf() * 6.0
	var _move: Tween
	var _base := 1.0
	var _air := 0.0:
		set(v):
			_air = v
			_pose()

	func _init(s: int) -> void:
		_seat = s

	func _ready() -> void:
		var tall: bool = Prefs.v.pieces == "pawn"
		_shadow = Sprite2D.new()
		_shadow.texture = UI.tex("glow")
		_shadow.modulate = Color(0.08, 0.03, 0.0, 0.75)
		_shadow.scale = Vector2(0.44, 0.34) if tall else Vector2(0.50, 0.46)
		_shadow.position = Vector2(4, 14)
		add_child(_shadow)
		_glow = Sprite2D.new()
		_glow.texture = UI.tex("glow")
		_glow.modulate = Color(1.0, 0.80, 0.25, 0)
		_glow.scale = Vector2.ONE * 0.72
		add_child(_glow)
		_pic = Sprite2D.new()
		_pic.texture = UI.piece_tex(_seat)
		_pic.scale = Vector2.ONE * (0.375 if tall else 0.335)
		if tall:
			_pic.offset = Vector2(0, -70)
		add_child(_pic)
		_badge = Badge.new()
		_badge.position = Vector2(30, -32) if not tall else Vector2(28, -56)
		_badge.visible = false
		add_child(_badge)

	func set_count(n: int) -> void:
		_badge.n = n
		_badge.visible = n > 1
		_badge.queue_redraw()

	func set_ready(on: bool) -> void:
		_ready_now = on
		if not on:
			_glow.modulate.a = 0
			_pic.position.y = 0

	func _process(delta: float) -> void:
		if _ready_now:
			_t += delta
			var b := 0.5 + 0.5 * sin(_t * 5.0)
			_glow.modulate.a = 0.75 + 0.25 * b
			_pic.position.y = -5.0 - 7.0 * absf(sin(_t * 4.0))

	func _pose() -> void:
		scale = Vector2.ONE * (_base * (1.0 + _air * 0.22))
		_pic.position.y = -_air * 46
		_shadow.position = Vector2(4 + _air * 14, 14 + _air * 20)
		_shadow.modulate.a = 0.75 - 0.35 * _air

	func _fresh() -> Tween:
		if _move:
			_move.kill()
		_move = create_tween()
		return _move

	func go(at: Vector2, s: float, smooth: bool) -> void:
		if not smooth:
			position = at
			_base = s
			_pose()
			return
		if position.is_equal_approx(at) and is_equal_approx(_base, s):
			return
		var tw := _fresh().set_parallel()
		tw.tween_property(self, "position", at, 0.16).set_ease(Tween.EASE_OUT).set_trans(Tween.TRANS_QUAD)
		tw.tween_method(func(v): _base = v; _pose(), _base, s, 0.16)

	func hop(at: Vector2, sec: float, s: float, high := 1.0) -> void:
		var tw := _fresh().set_parallel()
		tw.tween_property(self, "position", at, sec)
		tw.tween_method(func(v): _base = v, _base, s, sec)
		tw.tween_method(func(v): _air = sin(v * PI) * high, 0.0, 1.0, sec)
		await tw.finished
		# a small squash as it touches down
		var sq := create_tween()
		sq.tween_property(self, "scale", Vector2(1.12, 0.88) * _base, 0.035)
		sq.tween_property(self, "scale", Vector2.ONE * _base, 0.05)
		await sq.finished

	## Knocked off the board: spins through a high arc back to START.
	func tumble(home: Vector2) -> void:
		var from := position
		var top := (from + home) / 2 + Vector2(0, -260)
		var tw := _fresh().set_parallel()
		tw.tween_method(func(k: float):
			position = from.lerp(top, k).lerp(top.lerp(home, k), k)
			_air = sin(k * PI) * 1.8, 0.0, 1.0, 0.7).set_ease(Tween.EASE_IN_OUT).set_trans(Tween.TRANS_SINE)
		tw.tween_property(_pic, "rotation", TAU * 2, 0.7)
		tw.chain().tween_callback(func(): _pic.rotation = 0)


class Badge extends Node2D:
	var n := 1

	func _draw() -> void:
		draw_circle(Vector2(0, 2), 23, Color(0, 0, 0, 0.45), true, -1, true)
		draw_circle(Vector2.ZERO, 22, UI.INK, true, -1, true)
		draw_circle(Vector2.ZERO, 18.5, UI.CREAM, true, -1, true)
		var f := UI.font("bold")
		var t := str(n)
		var w := f.get_string_size(t, HORIZONTAL_ALIGNMENT_LEFT, -1, 30)
		draw_string(f, Vector2(-w.x / 2, 11), t, HORIZONTAL_ALIGNMENT_LEFT, -1, 30, UI.INK)
