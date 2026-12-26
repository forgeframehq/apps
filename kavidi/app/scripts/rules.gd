class_name Rules
extends RefCounted
## The game itself: board path, throws, moves, captures, the computer player.
## No drawing and no nodes in here, so it can be tested alone and reused by a server later.
##
## Seats run anticlockwise, the way the pieces travel: 0 bottom, 1 right, 2 top, 3 left.
## A piece's place is a step count along its own path:
##   0 START, 1..24 outer ring, 25..40 middle ring, 41..48 inner ring, 49 HOME.
## Step 1 is the crossed square next to that seat's START.

const OUTER_END := 24
const HOME := 49
const SEATS_FOR := {2: [0, 2], 3: [0, 1, 2], 4: [0, 1, 2, 3]}
## mouths up -> squares to move
const VALUE := [8, 1, 2, 3, 4]
const CROSSES: Array[Vector2i] = [Vector2i(3, 6), Vector2i(6, 3), Vector2i(3, 0), Vector2i(0, 3),
	Vector2i(1, 1), Vector2i(5, 1), Vector2i(1, 5), Vector2i(5, 5)]

static var _path: Array[Vector2i] = []

var seats: Array = []
var pieces := 4          # each; 2 makes a quick game
var pos := {}            # seat -> [one step count per piece]
var captured_once := {}  # seat -> bool, needed before the middle ring when `gate` is on
var turn := 0            # index into seats
var gate := true         # a player must capture once before going inside
var easy_entry := false  # true: any throw brings a piece in; false: only 1, 4 or 8
var big_run := 0         # 4s and 8s thrown in a row this turn
var _before := {}        # places and captures before that run began
var winner := -1
var rng := RandomNumberGenerator.new()


func _init(player_count := 2, piece_count := 4) -> void:
	pieces = piece_count
	rng.randomize()
	seats = SEATS_FOR[player_count].duplicate()
	for s in seats:
		pos[s] = []
		for p in pieces:
			pos[s].append(0)
		captured_once[s] = false


# --- board ---------------------------------------------------------------

## Squares seat 0 visits, from step 1 to HOME. Columns and rows are 0..6 from the top left.
static func path() -> Array[Vector2i]:
	if _path.is_empty():
		# outer ring anticlockwise from the middle of the bottom edge
		for x in range(3, 7): _path.append(Vector2i(x, 6))
		for y in range(5, -1, -1): _path.append(Vector2i(6, y))
		for x in range(5, -1, -1): _path.append(Vector2i(x, 0))
		for y in range(1, 7): _path.append(Vector2i(0, y))
		for x in range(1, 3): _path.append(Vector2i(x, 6))
		# diagonal step inside, then clockwise
		for y in range(5, 0, -1): _path.append(Vector2i(1, y))
		for x in range(2, 6): _path.append(Vector2i(x, 1))
		for y in range(2, 6): _path.append(Vector2i(5, y))
		for x in range(4, 1, -1): _path.append(Vector2i(x, 5))
		for y in range(4, 1, -1): _path.append(Vector2i(2, y))
		for x in range(3, 5): _path.append(Vector2i(x, 2))
		for y in range(3, 5): _path.append(Vector2i(4, y))
		_path.append(Vector2i(3, 4))
		_path.append(Vector2i(3, 3))
	return _path


## The square a seat's piece stands on. START lies just outside the 7 x 7 board.
static func cell(seat: int, step: int) -> Vector2i:
	var c: Vector2i = Vector2i(3, 7) if step == 0 else path()[step - 1]
	for i in seat:
		c = Vector2i(c.y, 6 - c.x)
	return c


static func is_safe(c: Vector2i) -> bool:
	return c == Vector2i(3, 3) or c in CROSSES


# --- throwing and moving -------------------------------------------------

## Four fair shells. true = mouth up.
func throw_shells() -> Array[bool]:
	var out: Array[bool] = []
	for i in 4:
		out.append(rng.randf() < 0.5)
	return out


static func value_of(shells: Array[bool]) -> int:
	return VALUE[shells.count(true)]


static func throws_again(value: int) -> bool:
	return value == 4 or value == 8


## Call once for every throw, before moving. The third 4 or 8 in a row loses the turn: everything that
## run brought is taken back, and this returns true.
func busts(value: int) -> bool:
	if not throws_again(value):
		big_run = 0
		return false
	if big_run == 0:
		_before = {"pos": pos.duplicate(true), "caps": captured_once.duplicate()}
	big_run += 1
	if big_run < 3:
		return false
	pos = _before.pos.duplicate(true)
	captured_once = _before.caps.duplicate()
	big_run = 0
	return true


func seat() -> int:
	return seats[turn]


## Where `value` takes a piece, or -1 if it cannot go.
func target(s: int, piece: int, value: int) -> int:
	var from: int = pos[s][piece]
	var to := from + value
	if from == HOME:
		return -1
	if from == 0:
		if not easy_entry:
			if value == 2 or value == 3:
				return -1
			to = 1
	elif from <= OUTER_END and to > OUTER_END and gate and not captured_once[s]:
		to -= OUTER_END  # not allowed inside yet: go round again
	if to > HOME:
		return -1  # HOME needs the exact throw
	var c := cell(s, to)
	if not is_safe(c):
		for o in seats:
			if o != s and pieces_on(o, c).size() >= 2:
				return -1  # a pair cannot be captured
	return to


## Every legal move for a throw: [{piece, from, to, hits: [[seat, piece]]}]. Pieces that stand
## together are listed once.
func moves(s: int, value: int) -> Array[Dictionary]:
	var out: Array[Dictionary] = []
	var seen := {}
	for p in pieces:
		var from: int = pos[s][p]
		if seen.has(from):
			continue
		var to := target(s, p, value)
		if to < 0:
			continue
		seen[from] = true
		out.append({"piece": p, "from": from, "to": to, "hits": _hits(s, to)})
	return out


## Plays a move and returns what happened, for the board to animate:
## {seat, piece, from, to, steps, hits, home, won, again}
func play(move: Dictionary, value: int) -> Dictionary:
	var s := seat()
	var p: int = move.piece
	pos[s][p] = move.to
	for h in move.hits:
		pos[h[0]][h[1]] = 0
		captured_once[s] = true
	if pos[s].count(HOME) == pieces:
		winner = s
	var ev := move.duplicate()
	ev.merge({"seat": s, "steps": steps_between(move.from, move.to), "home": move.to == HOME,
		"won": winner == s, "again": winner < 0 and (throws_again(value) or not move.hits.is_empty())})
	return ev


func next_turn() -> void:
	turn = (turn + 1) % seats.size()
	big_run = 0


## The steps a piece hops through, ending on `to`.
func steps_between(from: int, to: int) -> Array[int]:
	var out: Array[int] = []
	if from == 0 and to == 1:
		return [1]
	var i := from
	while i != to:
		i = 1 if i == OUTER_END and to < from else i + 1
		out.append(i)
	return out


func pieces_on(s: int, c: Vector2i) -> Array[int]:
	var out: Array[int] = []
	for p in pieces:
		if pos[s][p] > 0 and cell(s, pos[s][p]) == c:
			out.append(p)
	return out


func home_count(s: int) -> int:
	return pos[s].count(HOME)


func _hits(s: int, to: int) -> Array:
	var c := cell(s, to)
	if is_safe(c):
		return []
	var out := []
	for o in seats:
		if o != s:
			for q in pieces_on(o, c):
				out.append([o, q])
	return out


# --- computer player -----------------------------------------------------

## level 0 easy (often picks at random), 1 normal
func choose(s: int, options: Array[Dictionary], level := 1) -> Dictionary:
	if level == 0 and rng.randf() < 0.6:
		return options[rng.randi() % options.size()]
	var best := options[0]
	var best_score := -INF
	for m in options:
		var v := _judge(s, m) + rng.randf() * 0.5
		if v > best_score:
			best_score = v
			best = m
	return best


func _judge(s: int, m: Dictionary) -> float:
	var v := 0.0
	for h in m.hits:
		v += 30.0 + pos[h[0]][h[1]] * 0.6
		if gate and not captured_once[s]:
			v += 25.0
	if m.to == HOME:
		v += 28.0
	if m.from == 0:
		v += 16.0
	if m.to < m.from:
		v -= 6.0  # another lap
	v += _danger(s, m.from, m.piece) - _danger(s, m.to, m.piece)
	if is_safe(cell(s, m.to)) and m.to != HOME:
		v += 5.0
	return v + m.to * 0.08


## How much would be lost, times the chance that some rival's next throw lands here.
func _danger(s: int, step: int, piece: int) -> float:
	if step == 0 or step == HOME or is_safe(cell(s, step)):
		return 0.0
	var c := cell(s, step)
	for q in pieces_on(s, c):
		if q != piece:
			return 0.0  # a pair is safe
	var chance := 0.0
	var odds := {1: 0.25, 2: 0.375, 3: 0.25, 4: 0.0625, 8: 0.0625}
	for o in seats:
		if o == s:
			continue
		for p in pieces:
			if pos[o][p] == 0:
				continue
			for value in odds:
				var to := target(o, p, value)
				if to > 0 and cell(o, to) == c:
					chance += odds[value]
	return minf(chance, 1.0) * (8.0 + step * 0.6)


# --- saving --------------------------------------------------------------

func to_save() -> Dictionary:
	var d := _table(pos, captured_once)
	d.merge({"turn": turn, "gate": gate, "easy": easy_entry})
	if big_run > 0:
		var b := _table(_before.pos, _before.caps)
		b.turn = turn
		d.merge({"run": big_run, "before": b})
	return d


func _table(where: Dictionary, caps: Dictionary) -> Dictionary:
	return {"places": seats.map(func(s): return where[s].duplicate()), "caps": seats.map(func(s): return caps[s])}


static func valid_save(d) -> bool:
	if not d is Dictionary or not d.get("places") is Array or not d.get("caps") is Array:
		return false
	if not SEATS_FOR.has(d.places.size()) or d.caps.size() != d.places.size():
		return false
	for row in d.places:
		if not row is Array or row.size() != d.places[0].size() or not row.size() in [2, 4]:
			return false
		for st in row:
			if not st is float and not st is int or st < 0 or st > HOME:
				return false
	return int(d.get("turn", -1)) >= 0 and int(d.turn) < d.places.size()


static func from_save(d: Dictionary) -> Rules:
	var r := Rules.new(d.places.size(), d.places[0].size())
	for i in r.seats.size():
		var row := []
		for st in d.places[i]:
			row.append(int(st))
		r.pos[r.seats[i]] = row
		r.captured_once[r.seats[i]] = bool(d.caps[i])
	r.turn = int(d.turn)
	r.gate = bool(d.get("gate", true))
	r.easy_entry = bool(d.get("easy", false))
	var b = d.get("before")
	if valid_save(b) and b.places.size() == d.places.size() and b.places[0].size() == d.places[0].size():
		var old := from_save(b)
		r._before = {"pos": old.pos, "caps": old.captured_once}
		r.big_run = clampi(int(d.get("run", 0)), 1, 2)
	return r
