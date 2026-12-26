class_name BoardView
extends Control
## Draws the board and the pieces, shows where a throw can go, and animates what happened.

signal chosen(move: Dictionary)
signal peeked(seat: int, locked: bool)     # a piece is being held to see its way

const SIDE := 1080.0
## One square. The board pictures leave a quarter square spare round the START squares.
static var CELL := SIDE / 9.5
static var K := 1.0                        # size of things next to the 7 x 7 board's

var rules: Rules
var _tokens := {}                 # seat -> [Token]
var _words := {}                  # seat -> the lettering on its START square
var _options: Array[Dictionary] = []
var _marks: Marks
var _way: Way
var _press := {}                  # what the finger is on: {seat, piece, move, at}
var _layer: Node2D
var _fx: Node2D
var _shake := 0.0


func _init(r: Rules) -> void:
	rules = r
	CELL = SIDE / (r.size + 2.5)
	K = 9.5 / (r.size + 2.5)


func _ready() -> void:
	size = Vector2(SIDE, SIDE)
	custom_minimum_size = size
	var pic := UI.picture(UI.tex(("board5_" if rules.size == 5 else "board_") + Prefs.v.board), size)
	pic.size = size
	add_child(pic)
	for s in rules.seats:
		_paint_start(s)
	_way = Way.new()
	_way.rules = rules
	add_child(_way)
	_marks = Marks.new()
	_marks.rules = rules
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


## Each side's START square is in its own colour; the squares nobody plays from stay bare.
func _paint_start(s: int) -> void:
	for layer in ["start_" + Prefs.v.board, "start_mark"]:
		var t := UI.picture(UI.tex(layer), Vector2(CELL, CELL))
		t.size = Vector2(CELL, CELL)
		t.position = centre(rules.cell(s, 0)) - t.size / 2
		if layer != "start_mark":
			t.self_modulate = UI.seat_color(s)
		else:
			_words[s] = t
		add_child(t)


func centre(c: Vector2i) -> Vector2:
	return spot(rules, c)


static func spot(r: Rules, c: Vector2i) -> Vector2:
	return Vector2(SIDE, SIDE) / 2 + Vector2(c - Vector2i(r.mid, r.mid)) * CELL


## Arrows along the track for this seat (-1 for none).
func show_track(s: int) -> void:
	_way.track = s if Prefs.v.arrows else -1
	_way.queue_redraw()


## Puts every piece where the rules say. A side's pieces on one square stack up with a count;
## different sides share a crossed square corner by corner.
func arrange(smooth := true, skip: Array = []) -> void:
	var on := {}     # square -> {seat: [Token]}
	for s in rules.seats:
		for p in rules.pieces:
			var c := rules.cell(s, rules.pos[s][p])
			on.get_or_add(c, {}).get_or_add(s, []).append(_tokens[s][p])
		_words[s].visible = not rules.pos[s].has(0)     # no half-covered letters under waiting pieces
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
			var waiting: bool = c.x < 0 or c.y < 0 or c.x >= rules.size or c.y >= rules.size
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
					t.set_waiting(waiting)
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


## Press a piece to see its whole way HOME; let go on it to move it, slide off to leave it.
func _gui_input(e: InputEvent) -> void:
	if e is InputEventMouseMotion and not _press.is_empty():
		if e.position.distance_to(_press.at) > CELL * 0.9:
			_let_go()
		return
	if not (e is InputEventMouseButton and e.button_index == MOUSE_BUTTON_LEFT):
		return
	accept_event()
	if not e.pressed:
		var move: Dictionary = _press.get("move", {})
		_let_go()
		if not move.is_empty() and move in _options:
			chosen.emit(move)
		return
	_press = _under(e.position)
	if _press.is_empty():
		_way.hide_route()
		if not _options.is_empty():
			Sfx.play("nope", -8)
		return
	_press.at = e.position
	var from: int = rules.pos[_press.seat][_press.piece]
	if from < rules.home:
		_way.show_route(_press.seat, from)
		peeked.emit(_press.seat, not rules.captured_once[_press.seat] and from <= rules.outer_end)


func _let_go() -> void:
	_press = {}
	_way.fade_route()


## The move or piece nearest a finger. Tapping a piece that can move, or the square it can go to, both mean
## that move; any other piece, a rival's too, can be pressed to see its way.
func _under(at: Vector2) -> Dictionary:
	var best := {}
	var near := CELL * 0.72
	if not _options.is_empty():
		var s := rules.seat()
		for m in _options:
			for place in [[centre(rules.cell(s, m.from)), 0.0], [centre(rules.cell(s, m.to)), 4.0]]:
				var d: float = at.distance_to(place[0]) + place[1]
				if d < near:
					near = d
					best = {"seat": s, "piece": m.piece, "move": m}
	for s in _tokens:
		for p in rules.pieces:
			var d: float = at.distance_to(_tokens[s][p].position) + 6.0
			if d < near:
				near = d
				best = {"seat": s, "piece": p, "move": {}}
	return best


# --- what happened -------------------------------------------------------

func animate(ev: Dictionary) -> void:
	_way.hide_route()
	var t: Token = _tokens[ev.seat][ev.piece]
	t.z_index = 20
	t.set_waiting(false)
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
		await t.hop(centre(rules.cell(ev.seat, st)), 0.30 if big else pace, 1.0, 1.9 if big else 1.0)
		if not is_inside_tree(): return
		Sfx.play("step", -3)
	if not ev.hits.is_empty():
		await _capture(ev)
		if not is_inside_tree(): return
	elif ev.home:
		Sfx.play("home")
		Prefs.buzz(60, 0.7)
		_burst(centre(Vector2i(rules.mid, rules.mid)), UI.seat_color(ev.seat), 40)
		_burst(centre(Vector2i(rules.mid, rules.mid)), UI.GOLD, 40)
		_ring(centre(Vector2i(rules.mid, rules.mid)), UI.GOLD)
	t.z_index = 0
	arrange()
	await get_tree().create_timer(0.16).timeout


func _capture(ev: Dictionary) -> void:
	var at := centre(rules.cell(ev.seat, ev.to))
	var color: Color = UI.seat_color(ev.hits[0][0])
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
		v.tumble(centre(rules.cell(ev.hits[k][0], 0)))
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
		draw_arc(Vector2.ZERO, 30 + t * BoardView.CELL * 1.6, 0, TAU, 64, Color(color, 1 - t), 16 * (1 - t) + 1, true)


## Lit squares: where the throw can take you, and a trail of dots to show the way.
class Marks extends Node2D:
	var rules: Rules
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
		var r := BoardView.CELL * 0.465
		for m in _moves:
			var hit: bool = not m.hits.is_empty()
			var col := Color("ff5a3c") if hit else Color("ffbe2e")
			var at := BoardView.spot(rules, rules.cell(_seat, m.to))
			var box := Rect2(at - Vector2(r, r), Vector2(r, r) * 2)
			# a dark edge first, so the light shows on pale marble as well as on teak
			draw_style_box(UI.flat(Color(0.35, 0.13, 0.0, 0.0), 15, 5, Color(0.35, 0.13, 0.0, 0.8)), box.grow(4))
			draw_style_box(UI.flat(Color(col, 0.45 + 0.22 * beat), 12, 7, Color(col.lightened(0.3), 0.85 + 0.15 * beat)), box)
			var steps := rules.steps_between(m.from, m.to)
			for k in steps.size() - 1:
				var p := BoardView.spot(rules, rules.cell(_seat, steps[k]))
				var lit := 0.5 + 0.5 * sin(_t * 7.0 - k * 1.1)
				draw_circle(p, 13 * BoardView.K, Color(0.25, 0.10, 0.02, 0.55), true, -1, true)
				draw_circle(p, (9 + lit * 2) * BoardView.K, Color(col.lightened(0.2), 0.75 + 0.25 * lit), true, -1, true)
			if hit:
				# crossed swords would be shouty; a target ring says "you can take this"
				draw_arc(at, r * (0.80 + 0.08 * beat), 0, TAU, 48, col.lightened(0.45), 7, true)


## The track. Faint arrows from square to square for the side that is playing, and, while a piece is
## pressed, a lit ribbon with running arrows along everything it still has to walk.
class Way extends Node2D:
	var rules: Rules
	var track := -1
	var _seat := -1
	var _from := 0
	var _t := 0.0
	var _on := 0.0
	var _fade: Tween

	func show_route(s: int, from: int) -> void:
		if _fade: _fade.kill()
		_seat = s
		_from = from
		_t = 0.0
		_on = 1.0
		queue_redraw()

	func fade_route() -> void:
		if _seat < 0: return
		if _fade: _fade.kill()
		_fade = create_tween()
		_fade.tween_interval(maxf(0.0, 1.3 - _t))     # a quick tap still shows the way for a moment
		_fade.tween_property(self, "_on", 0.0, 0.35)
		_fade.tween_callback(hide_route)

	func hide_route() -> void:
		_seat = -1
		queue_redraw()

	func _process(delta: float) -> void:
		if _seat >= 0:
			_t += delta
			queue_redraw()

	func _at(s: int, step: int) -> Vector2:
		return BoardView.spot(rules, rules.cell(s, step))

	func _arrow(a: Vector2, b: Vector2, size: float, color: Color, edge: Color) -> void:
		var d := (b - a).normalized()
		var n := d.orthogonal()
		var m := (a + b) / 2
		var pts := PackedVector2Array([m - d * size * 0.55 + n * size, m + d * size * 0.55, m - d * size * 0.55 - n * size])
		draw_polyline(pts, edge, size * 0.95, true)
		draw_polyline(pts, color, size * 0.48, true)

	func _draw() -> void:
		if track >= 0 and _seat < 0:
			var c: Color = UI.seat_color(track)
			for i in rules.home:
				_arrow(_at(track, i), _at(track, i + 1), 11.0 * BoardView.K, Color(c, 0.85), Color(1.0, 0.97, 0.88, 0.60))
		if _seat < 0:
			return
		var col: Color = UI.seat_color(_seat)
		var line := PackedVector2Array()
		for i in range(_from, rules.home + 1):
			line.append(_at(_seat, i))
		var locked: bool = not rules.captured_once[_seat] and _from <= rules.outer_end
		var gate := rules.outer_end - _from          # the ribbon is paler beyond here until a capture
		# in two strokes: what is open, and (paler) what a capture still has to open
		var cut := clampi(gate, 0, line.size() - 1) if locked else line.size() - 1
		for part in [[line.slice(cut), 0.42], [line.slice(0, cut + 1), 1.0]]:
			if part[0].size() > 1:
				draw_polyline(part[0], Color(0.12, 0.04, 0.0, 0.62 * part[1] * _on), 40 * BoardView.K, true)
				draw_polyline(part[0], Color(col.lightened(0.15), part[1] * _on), 25 * BoardView.K, true)
		for k in line.size() - 1:
			var pale := 0.5 if locked and k >= gate else 1.0
			var run := pow(0.5 + 0.5 * sin(_t * 7.0 - k * 0.8), 3.0)
			_arrow(line[k], line[k + 1], (10.0 + 4.0 * run) * BoardView.K, Color(1.0, 0.93 + 0.07 * run, 0.70 + 0.3 * run, (0.75 + 0.25 * run) * pale * _on),
				Color(0.15, 0.04, 0.0, 0.0))
		var beat := 0.5 + 0.5 * sin(_t * 5.0)
		draw_arc(line[-1], BoardView.CELL * (0.40 + 0.05 * beat), 0, TAU, 48, Color(1.0, 0.85, 0.35, (0.5 if locked else 1.0) * _on), 8 * BoardView.K, true)


class Token extends Node2D:
	var lift := 0
	var _seat: int
	var _pic: Sprite2D
	var _shadow: Sprite2D
	var _glow: Sprite2D
	var _badge: Badge
	var _ready_now := false
	var _waiting := false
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

	## On START the square has the piece's own colour, so a cream rim sets the piece off.
	func set_waiting(on: bool) -> void:
		if on != _waiting:
			_waiting = on
			_shadow.visible = not on
			queue_redraw()

	func _draw() -> void:
		if not _waiting:
			return
		var tall: bool = Prefs.v.pieces == "pawn"
		var at := Vector2(0, -9) if tall else Vector2.ZERO
		var r := 39.0 if tall else 44.0
		draw_circle(at + Vector2(3, 6), r + 3, Color(0, 0, 0, 0.35), true, -1, true)
		draw_circle(at, r, UI.CREAM, true, -1, true)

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
		scale = Vector2.ONE * (_base * BoardView.K * (1.0 + _air * 0.22))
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
		sq.tween_property(self, "scale", Vector2(1.12, 0.88) * _base * BoardView.K, 0.035)
		sq.tween_property(self, "scale", Vector2.ONE * _base * BoardView.K, 0.05)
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
