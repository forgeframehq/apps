extends SceneTree
# Films movements with the real player code: --fixed-fps 30 --script res://dev/reel.gd -- outdir name[,name]
func _initialize():
	var a := OS.get_cmdline_user_args(); var out: String = a[0]; Moves.setup(); var w := Node3D.new(); root.add_child(w); root.msaa_3d = Viewport.MSAA_4X
	var g := Ground.new(); w.add_child(g); var cam := Camera3D.new(); cam.far = 900; w.add_child(cam); cam.current = true; await process_frame
	for n in a[1].split(","):
		var p := Player.make(Player.Role.BATTER, "herons", 0, true); w.add_child(p); p.position = Vector3(.55, 0, -8.8); p.rotation.y = -PI / 2; p.perform(Moves.stance, 0.0, 1.0, 0.0)
		var secs := 2.2; var side := false; var name := n
		if n.ends_with("-side"): side = true; name = n.trim_suffix("-side")
		var bz := {"drive": Vector3(.72, .32, .42), "loft": Vector3(.66, .36, .36)}
		for f in int(secs * 30):
			if f == 9 and name != "run": p.perform(Moves.shot(name, bz[name], 0.34, 15.0 if name == "drive" else -5.0, name == "loft"), 0.0, 1.0, 0.12)
			if f == 4 and name == "run": p.roams = true; p.legs = 1; p.goal = Vector3(-1.4, 0, 8.6); p.wait = 0.0
			var q := p.position + Vector3(0, .95, 0)
			if name == "run": cam.fov = 34; cam.look_at_from_position(q + (Vector3(-4.6, .5, 2.4) if side else Vector3(-1.6, .9, -5.0)), q)
			elif side: cam.fov = 34; cam.look_at_from_position(q + Vector3(-3.2, .5, 3.4), q + Vector3(0, .12, .2))
			else: cam.fov = 21; cam.look_at_from_position(Vector3(0.02, 1.62, -17.3), Vector3(.30, 1.02, -8.8))
			await process_frame; root.get_texture().get_image().save_jpg("%s/%s_%03d.jpg" % [out, n, f], 0.9)
		p.free()
	quit()
