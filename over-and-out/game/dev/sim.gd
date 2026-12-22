extends SceneTree
# Checks the ball and the scoring without graphics: godot --headless --path game --script res://dev/sim.gd
func _initialize():
	var rng := RandomNumberGenerator.new(); rng.seed = 1
	var from := Vector3(-0.3, 2.15, 8.6); var worst := 0.0
	print("kind            kph  bounce->height at bat  time  drift")
	for z in [-8.3, -6, -3.3, 1.5]:
		for sw in [-4.0, 4.0]:
			var p := Ball.delivery({"from": from, "kph": 118.0, "x": -0.1, "z": z, "swing": sw, "seam": 0.0, "hop": 0.64})
			var b: Vector3 = p["pts"][p["bounce_i"]]; worst = maxf(worst, Vector2(b.x + 0.1, b.z - z).length())
			var t := Ball.time_at_z(p, -8.2); var q := Ball.at(p, t)
			print("z %5.1f swing %4.1f  h %.2f  t %.3f  x at bat %.2f  start vx line %.2f" % [z, sw, q.y, t, q.x, p["pts"][60].x])
	print("worst landing error m: ", worst)
	if worst > 0.05: print("FAIL landing"); quit(1); return
	var homes := Rules.FIELDS["Balanced"].duplicate(); homes["bowler"] = Vector2(-0.6, 6.5)
	for skill in [0.015, 0.035, 0.06, 0.10]:
		for loft in [false, true]:
			var n := 500; var tot := 0; var w := 0; var c := {}
			for i in n:
				var d := Rules.pick_ball(rng, i % 6, 0.88, 8); d["from"] = from
				var p := Ball.delivery(d); var bx := 0.35; var bz := -8.84
				var a := rng.randf_range(-110, 110)
				var pre := Ball.at(p, Ball.time_at_z(p, bz + 0.6))
				bx = clampf(bx + clampf(pre.x + 0.4 - bx, -0.25, 0.25), -0.1, 0.8)
				a = rng.randf_range(-100, -10) if bx - pre.x < 0.3 else rng.randf_range(-20, 100)
				var k := Rules.pick_stroke(a, pre.y, bx - pre.x, loft, false)
				var tc := Ball.time_at_z(p, bz + Rules.STROKES[k][0]); var cp := Ball.at(p, tc)
				var s := Rules.strike(k, {"angle": a, "err": rng.randfn(0, skill), "wide": bx - cp.x, "height": cp.y, "loft": loft, "fit": 0.9, "window": 0.11}, rng)
				var r := ""; var runs := 0
				if s["contact"] == "none": r = Rules.beaten(p, bx, bz, true)["what"]
				else:
					var f := Rules.field(Ball.hit(cp, s["vel"]), homes, rng); r = f["what"]; runs = f["runs"]
					if r == "stop": r = "run%d" % runs
				if r in ["bowled", "lbw", "catch"]: w += 1
				tot += runs; c[r] = c.get(r, 0) + 1
			print("skill %.3f loft %s: %.1f runs an over, wicket every %.1f balls  %s" % [skill, loft, tot * 6.0 / n, n / maxf(1, w), c])
	quit()
