extends SceneTree
## Rules check: godot --headless --path app -s tests/test_rules.gd [-- games [players]]
## Plays whole games computer against computer and checks the board after every move.

var fails := 0


func check(ok: bool, what: String) -> void:
	if not ok:
		fails += 1
		printerr("FAIL: ", what)


func _init() -> void:
	board()
	cases()
	var args := OS.get_cmdline_user_args()
	var games := int(args[0]) if args.size() else 4
	for n in [int(args[1])] if args.size() > 1 else [2, 3, 4]:
		for count in [2, 4]:
			for gate in [true, false]:
				for easy in [false, true]:
					sample(n, count, gate, easy, games)
	print("RULES ", "OK" if fails == 0 else "%d FAILED" % fails)
	quit(0 if fails == 0 else 1)


func board() -> void:
	var p := Rules.path()
	check(p.size() == 49, "49 steps")
	var seen := {}
	for i in p.size():
		check(not seen.has(p[i]), "square %s visited twice" % p[i])
		seen[p[i]] = true
		if i:
			var d := (p[i] - p[i - 1]).abs()
			check(maxi(d.x, d.y) == 1, "step %d jumps" % i)
	for s in 4:
		check(Rules.is_safe(Rules.cell(s, 1)), "seat %d enters on a cross" % s)
		check(Rules.is_safe(Rules.cell(s, 25)), "seat %d goes inside on a cross" % s)
		check(Rules.cell(s, 49) == Vector2i(3, 3), "seat %d ends at HOME" % s)
	check(Rules.cell(1, 0) == Vector2i(7, 3) and Rules.cell(2, 0) == Vector2i(3, -1), "START places")


func cases() -> void:
	var r := Rules.new(2)
	check(r.moves(0, 2).is_empty() and r.moves(0, 3).is_empty(), "2 and 3 do not enter")
	check(r.moves(0, 1).size() == 1 and r.moves(0, 8)[0].to == 1, "1 and 8 enter on the cross")
	# capture on an open square
	r.pos[0] = [3, 0, 0, 0]
	r.pos[2] = [17, 0, 0, 0]  # seat 2 step 17 = seat 0 step 5
	check(Rules.cell(2, 17) == Rules.cell(0, 5), "shared square")
	var m := r.moves(0, 2)[0]
	check(m.hits == [[2, 0]], "capture found")
	var ev := r.play(m, 2)
	check(r.pos[2][0] == 0 and ev.again and r.captured_once[0], "captured piece goes back, throw again")
	# a pair is protected, a crossed square too
	r.pos[0] = [3, 0, 0, 0]
	r.pos[2] = [17, 17, 0, 0]
	check(r.moves(0, 2).is_empty(), "pair blocks")
	r.pos[0] = [5, 0, 0, 0]
	r.pos[2] = [19, 0, 0, 0]
	check(Rules.cell(2, 19) == Rules.cell(0, 7), "shared square 2")
	r.pos[0] = [10, 0, 0, 0]
	r.pos[2] = [1, 0, 0, 0]
	check(Rules.cell(2, 1) == Rules.cell(0, 13), "opposite cross")
	check(r.moves(0, 3)[0].hits.is_empty(), "no capture on a cross")
	# the gate, and the exact throw home
	r.captured_once[0] = false
	r.pos[0] = [23, 0, 0, 0]
	check(r.moves(0, 3)[0].to == 2, "goes round again without a capture")
	check(str(r.steps_between(23, 2)) == "[24, 1, 2]", "hops past START")
	r.captured_once[0] = true
	check(r.moves(0, 3)[0].to == 26, "goes inside after a capture")
	r.pos[0] = [47, 49, 49, 49]
	check(r.moves(0, 3).is_empty(), "overshoot is not a move")
	ev = r.play(r.moves(0, 2)[0], 2)
	check(ev.won and r.winner == 0, "last piece home wins")
	# three 4s or 8s in a row: the run is taken back, captures too, even across a save
	r = Rules.new(2)
	r.pos[0] = [1, 0, 0, 0]
	r.pos[2] = [17, 0, 0, 0]
	check(not r.busts(4), "first 4 stands")
	r.play(r.moves(0, 4)[0], 4)
	check(r.pos[0][0] == 5 and r.pos[2][0] == 0 and r.captured_once[0], "4 captures")
	r = Rules.from_save(JSON.parse_string(JSON.stringify(r.to_save())))
	check(not r.busts(8), "second stands")
	r.play(r.moves(0, 8)[0], 8)
	check(r.busts(4), "third loses the turn")
	check(r.pos[0] == [1, 0, 0, 0] and r.pos[2] == [17, 0, 0, 0] and not r.captured_once[0], "all three undone")
	check(not r.busts(4) and not r.busts(4) and not r.busts(1) and not r.busts(4), "a small throw breaks the run")


func sample(n: int, count: int, gate: bool, easy: bool, games: int) -> void:
	var total := 0
	var longest := 0
	var hits := 0
	var wins := {}
	for g in games:
		var r := Rules.new(n, count)
		r.rng.seed = g * 7919 + n
		r.gate = gate
		r.easy_entry = easy
		var throws := 0
		while r.winner < 0 and throws < 6000:
			throws += 1
			var v := Rules.value_of(r.throw_shells())
			if r.busts(v):
				_sane(r)
				r.next_turn()
				continue
			var opts := r.moves(r.seat(), v)
			var again := Rules.throws_again(v)
			if opts.size():
				var ev := r.play(r.choose(r.seat(), opts), v)
				hits += ev.hits.size()
				again = ev.again
				check(ev.steps.back() == ev.to, "hop list ends on the target")
				_sane(r)
			if not again:
				r.next_turn()
		check(r.winner >= 0, "game %d (%d players) never ended" % [g, n])
		wins[r.winner] = wins.get(r.winner, 0) + 1
		total += throws
		longest = maxi(longest, throws)
	print("%d players, %d pieces, capture first %s, easy entry %s: average %d throws, longest %d, %.1f captures, wins %s" % [
		n, count, gate, easy, total / games, longest, float(hits) / games, wins])


func _sane(r: Rules) -> void:
	var owner := {}
	for s in r.seats:
		for st in r.pos[s]:
			check(st >= 0 and st <= Rules.HOME, "step in range")
			var c := Rules.cell(s, st)
			if st > 0 and not Rules.is_safe(c):
				check(owner.get(c, s) == s, "two sides share open square %s" % c)
				owner[c] = s
