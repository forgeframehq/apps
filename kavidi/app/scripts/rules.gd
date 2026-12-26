class_name Rules
extends RefCounted
## The game itself: board path, throws, moves, captures, the computer player.
## No drawing and no nodes in here, so it can be tested alone and reused by a server later.
##
## Seats run anticlockwise, the way the pieces travel: 0 bottom, 1 right, 2 top, 3 left.
## A piece's place is a step count along its own path:
##   0 START, then the outer ring, then inwards ring by ring the other way, and last HOME.
##   7 x 7: 1..24 outer, 25..40 middle, 41..48 inner, 49 HOME.  5 x 5: 1..16 outer, 17..24 inner, 25 HOME.
## Step 1 is the crossed square next to that seat's START.

const SEATS_FOR := {2: [0, 2], 3: [0, 1, 2], 4: [0, 1, 2, 3]}
## mouths up -> squares to move
const VALUE := [8, 1, 2, 3, 4]
## throws that bring a piece in
const ENTRY := [4, 8]

static var _paths := {}

var size := 7            # squares along a side, 7 or 5
var mid := 3             # HOME's column and row
var outer_end := 24      # last step of the outer ring
var home := 49           # last step
var seats: Array = []
var pieces := 4          # each
var pos := {}            # seat -> [one step count per piece]
var captured_once := {}  # seat -> bool, needed before going inside
var turn := 0            # index into seats
var big_run := 0         # 4s and 8s thrown in a row this turn
var _before := {}        # places and captures before that run began
var winner := -1
var rng := RandomNumberGenerator.new()


func _init(player_count := 2, board_size := 7, piece_count := 4) -> void:
	size = board_size
	mid = size / 2
	outer_end = 4 * (size - 1)
	home = size * size
	pieces = piece_count
	rng.randomize()
	seats = SEATS_FOR[player_count].duplicate()
	for s in seats:
		pos[s] = []
		for p in pieces:
			pos[s].append(0)
		captured_once[s] = false


# --- board ---------------------------------------------------------------

## Squares seat 0 visits, from step 1 to HOME. Columns and rows count from the top left.
static func path(n := 7) -> Array[Vector2i]:
	if _paths.has(n):
		return _paths[n]
	var out: Array[Vector2i] = []
	var m := n / 2
	# outer ring anticlockwise from the middle of the bottom edge
	for x in range(m, n): out.append(Vector2i(x, n - 1))
	for y in range(n - 2, -1, -1): out.append(Vector2i(n - 1, y))
	for x in range(n - 2, -1, -1): out.append(Vector2i(x, 0))
	for y in range(1, n): out.append(Vector2i(0, y))
	for x in range(1, m): out.append(Vector2i(x, n - 1))
	# then each ring inside it clockwise, starting from its bottom left corner
	for r in range(1, m):
		var hi := n - 1 - r
		for y in range(hi, r - 1, -1): out.append(Vector2i(r, y))
		for x in range(r + 1, hi + 1): out.append(Vector2i(x, r))
		for y in range(r + 1, hi + 1): out.append(Vector2i(hi, y))
		for x in range(hi - 1, r, -1): out.append(Vector2i(x, hi))
	out.append(Vector2i(m, m))
	_paths[n] = out
	return out


## The square a seat's piece stands on. START lies just outside the board.
func cell(seat_: int, step: int) -> Vector2i:
	var c: Vector2i = Vector2i(mid, size) if step == 0 else path(size)[step - 1]
	for i in seat_:
		c = Vector2i(c.y, size - 1 - c.x)
	return c


## HOME, the four entry squares, and on the big board the four crosses inside.
func is_safe(c: Vector2i) -> bool:
	var d := (c - Vector2i(mid, mid)).abs()
	return d == Vector2i.ZERO or (mini(d.x, d.y) == 0 and maxi(d.x, d.y) == mid) or (size == 7 and d == Vector2i(2, 2))


# --- throwing and moving -------------------------------------------------

## Four fair shells. true = mouth up.
func throw_shells() -> Array[bool]:
	var out: Array[bool] = []
	for i in 4:
		out.append(rng.randf() < 0.5)
	return out


static func value_of(shells: Array[bool]) -> int:
	return VALUE[shells.count(true)]


## "1" or "4 or 8", for the words on the screen
static func entry_words() -> String:
	return " or ".join(ENTRY.map(func(v): return str(v)))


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
	if from == home:
		return -1
	if from == 0:
		if not value in ENTRY:
			return -1
		to = 1
	elif from <= outer_end and to > outer_end and not captured_once[s]:
		to -= outer_end  # not allowed inside yet: go round again
	if to > home:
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
	if pos[s].count(home) == pieces:
		winner = s
	var ev := move.duplicate()
	ev.merge({"seat": s, "steps": steps_between(move.from, move.to), "home": move.to == home,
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
		i = 1 if i == outer_end and to < from else i + 1
		out.append(i)
	return out


func pieces_on(s: int, c: Vector2i) -> Array[int]:
	var out: Array[int] = []
	for p in pieces:
		if pos[s][p] > 0 and cell(s, pos[s][p]) == c:
			out.append(p)
	return out


func home_count(s: int) -> int:
	return pos[s].count(home)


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
		if not captured_once[s]:
			v += 25.0
	if m.to == home:
		v += 28.0
	if m.from == 0:
		v += 16.0
	if m.to < m.from:
		v -= 6.0  # another lap
	v += _danger(s, m.from, m.piece) - _danger(s, m.to, m.piece)
	if is_safe(cell(s, m.to)) and m.to != home:
		v += 5.0
	return v + m.to * 0.08


## How much would be lost, times the chance that some rival's next throw lands here.
func _danger(s: int, step: int, piece: int) -> float:
	if step == 0 or step == home or is_safe(cell(s, step)):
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
	d.merge({"turn": turn, "size": size})
	if big_run > 0:
		var b := _table(_before.pos, _before.caps)
		b.turn = turn
		b.size = size
		d.merge({"run": big_run, "before": b})
	return d


func _table(where: Dictionary, caps: Dictionary) -> Dictionary:
	return {"places": seats.map(func(s): return where[s].duplicate()), "caps": seats.map(func(s): return caps[s])}


static func valid_save(d) -> bool:
	if not d is Dictionary or not d.get("places") is Array or not d.get("caps") is Array:
		return false
	if not SEATS_FOR.has(d.places.size()) or d.caps.size() != d.places.size():
		return false
	var n := int(d.get("size", 7))
	if n != 5 and n != 7:
		return false
	for row in d.places:
		if not row is Array or row.size() != d.places[0].size() or not row.size() in [2, 4]:
			return false
		for st in row:
			if not st is float and not st is int or st < 0 or st > n * n:
				return false
	return int(d.get("turn", -1)) >= 0 and int(d.turn) < d.places.size()


static func from_save(d: Dictionary) -> Rules:
	var r := Rules.new(d.places.size(), int(d.get("size", 7)), d.places[0].size())
	for i in r.seats.size():
		var row := []
		for st in d.places[i]:
			row.append(int(st))
		r.pos[r.seats[i]] = row
		r.captured_once[r.seats[i]] = bool(d.caps[i])
	r.turn = int(d.turn)
	var b = d.get("before")
	if valid_save(b) and int(b.get("size", 7)) == r.size and b.places.size() == d.places.size() and b.places[0].size() == d.places[0].size():
		var old := from_save(b)
		r._before = {"pos": old.pos, "caps": old.captured_once}
		r.big_run = clampi(int(d.get("run", 0)), 1, 2)
	return r
