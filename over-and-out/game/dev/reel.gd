extends SceneTree
# Films movements with the real player code: --fixed-fps 30 --script res://dev/reel.gd -- outdir name[,name] [first frame] [last frame]
func _initialize():
	var a := OS.get_cmdline_user_args(); var out: String = a[0]; Moves.setup(); var w := Node3D.new(); root.add_child(w); root.msaa_3d = Viewport.MSAA_4X
	var g := Ground.new(); w.add_child(g); var cam := Camera3D.new(); cam.far = 900; w.add_child(cam); cam.current = true; await process_frame
	var first := int(a[2]) if a.size() > 2 else 0; var last := int(a[3]) if a.size() > 3 else 9999
	for n in a[1].split(","):
		var p := Player.make(Player.Role.BATTER, "herons", 0, true); w.add_child(p); p.position = Vector3(.55, 0, -8.8); p.rotation.y = -PI / 2; p.perform(Moves.stance, 0.0, 1.0, 0.0)
		var side := n.ends_with("-side"); var name := n.trim_suffix("-side"); var secs := 2.2 if name == "run" else 3.1
		p.taps = name == "loft"; p.wait_for_ball()                    # one stance each
		var bz := {"drive": Vector3(.72, .32, .42), "loft": Vector3(.66, .36, .36)}; var turn := {"drive": 15.0, "loft": -5.0}
		var ball := MeshInstance3D.new(); var sm := SphereMesh.new(); sm.radius = .036; sm.height = .072; ball.mesh = sm; var bm := StandardMaterial3D.new(); bm.albedo_color = Color("f4f2ea"); sm.material = bm; w.add_child(ball)
		const LIFT := 34; const HIT := 46
		for f in int(secs * 30):
			if name != "run":
				if f == LIFT - 6: p.lift_bat()
				if f == HIT: p.perform(Moves.shot(name, bz[name], 0.34, turn[name], name == "loft"), 0.0, 1.0, 0.12)
				var t := (f - HIT) / 30.0 - 0.34; var c := Vector3(.55 - bz[name].z, bz[name].y, -8.8 + bz[name].x); var pitch := Vector3(.05, .036, -3.4)
				ball.visible = t > -0.62
				if t < -0.17: var u := (t + 0.62) / 0.45; ball.position = Vector3(-.45, 2.1, 9.0).lerp(pitch, u) + Vector3(0, .35 * 4 * u * (1 - u), 0)
				elif t < 0.0: var u := (t + 0.17) / 0.17; ball.position = pitch.lerp(c, u) + Vector3(0, .10 * 4 * u * (1 - u), 0)
				else: var d := deg_to_rad(turn[name]); ball.position = c + Vector3(-sin(d), .62 if name == "loft" else .02, cos(d)) * 30.0 * t - Vector3(0, 4.9 * t * t if name == "loft" else 0.0, 0); ball.position.y = maxf(.036, ball.position.y)
			else: ball.visible = false
			if f == 4 and name == "run": p.roams = true; p.legs = 1; p.goal = Vector3(-1.4, 0, 8.6); p.wait = 0.0
			var q := p.position + Vector3(0, .95, 0)
			if name == "run": cam.fov = 34; cam.look_at_from_position(q + (Vector3(-4.6, .5, 2.4) if side else Vector3(-1.6, .9, -5.0)), q)
			elif side: cam.fov = 34; cam.look_at_from_position(q + Vector3(-3.2, .5, 3.4), q + Vector3(0, .12, .2))
			else: cam.fov = 21; cam.look_at_from_position(Vector3(0.02, 1.62, -17.3), Vector3(.30, 1.02, -8.8))
			RenderingServer.render_loop_enabled = f >= first      # frames before the first are played but not drawn
			await process_frame
			if f > last: break
			if f >= first: root.get_texture().get_image().save_jpg("%s/%s_%03d.jpg" % [out, n, f], 0.9)
		p.free(); ball.free()
	quit()
