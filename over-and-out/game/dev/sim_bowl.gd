extends SceneTree
# How the computer bats against good and bad bowling: godot --headless --path game --script res://dev/sim_bowl.gd
func _initialize():
	var rng := RandomNumberGenerator.new(); rng.seed = 5
	var from := Vector3(-0.3, 2.15, 8.6)
	var plans := {"half-volleys on the stumps": ["FAST", Vector2(0, -5.6)], "same good-length ball": ["OUTSWING", Vector2(-0.1, -3.4)], "mixed, good spots": ["mix", Vector2.ZERO], "mixed, wild release": ["wild", Vector2.ZERO], "short and wide": ["FAST", Vector2(-0.7, 0.5)]}
	for level in 3:
		for name in plans:
			var overs := 200; var tot := 0; var w := 0; var balls := 0; var c := {}; var held := 0; var goal: int = [15, 14, 13][level]
			for o in overs:
				var need := goal; var left := 6; var wl := 2; var last := 0.0; var lk := ""
				while left > 0 and wl > 0 and need > 0:
					var k: String = plans[name][0]; var aim: Vector2 = plans[name][1]; var e := rng.randfn(0, 0.03)
					if k in ["mix", "wild"]:
						e = rng.randfn(0, 0.03 if k == "mix" else 0.16); k = Rules.BALLS.keys()[rng.randi() % 5]; aim = [Vector2(-0.05, -8.1), Vector2(-0.15, -3.4), Vector2(-0.1, 1.0), Vector2(-0.3, -3.0)][rng.randi() % 4]
						if k == "INSWING": aim.x -= 0.12
					if e > Rules.NO_BALL: need -= 1; tot += 1; continue
					var d := Rules.player_ball(k, aim, e, rng, 0.95); d["from"] = from; var p := Ball.delivery(d); var z := -8.8
					var homes: Dictionary = Rules.FIELDS["Balanced"].duplicate(); homes["bowler"] = Vector2(-0.6, 6.5)
					var a := Ai.plan(p, {"need": need, "balls": left, "wickets_left": wl, "target": goal, "level": level, "last_kph": last, "repeat": lk == k, "homes": homes, "x": 0.36, "z": z}, rng)
					last = p["kph"]; lk = k; left -= 1; balls += 1
					var runs := 0; var r := "left"
					var pr := Ball.at(p, Ball.time_at_z(p, z + 0.45)); var kind := Rules.pick_stroke(a["angle"], pr.y, a["x"] - pr.x, a["loft"], a["tap"])
					var cp := Ball.at(p, Ball.time_at_z(p, z + Rules.STROKES[kind][1 if a["back"] else 0]))
					var bz: float = p["pts"][p["bounce_i"]].z; var s := {"contact": "none"}
					if a["play"]: s = Rules.strike(kind, {"angle": a["angle"], "err": a["err"], "wide": a["x"] - cp.x, "height": cp.y, "loft": a["loft"], "soft": a["soft"], "fit": Rules.foot_fit(a["back"], bz), "window": 0.11}, rng)
					if s["contact"] == "none":
						r = Rules.beaten(p, a["x"], z, a["play"])["what"]; if r == "wide": runs = 1
					else:
						var f := Rules.field(Ball.hit(cp, s["vel"]), homes, rng); r = f["what"]; runs = f["runs"]
						if r == "stop": r = "run%d" % runs
					if r in ["bowled", "lbw", "catch"]: wl -= 1; w += 1
					need -= runs; tot += runs; c[r] = c.get(r, 0) + 1
				if need > 1: held += 1
			print("level %d  %-28s defended %d: %d%%, %.1f runs an over, wicket every %.1f balls  %s" % [level, name, goal - 1, held * 100 / overs, tot * 6.0 / balls, balls / maxf(1, w), c])
	quit()
