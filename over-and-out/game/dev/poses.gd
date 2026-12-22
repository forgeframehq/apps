extends SceneTree
# Contact sheet of movements: --script res://dev/poses.gd -- outdir name [name...]
func _initialize():
	var a := OS.get_cmdline_user_args()
	Moves.setup()
	var w := Node3D.new(); root.add_child(w)
	var env := WorldEnvironment.new(); env.environment = Environment.new()
	env.environment.background_mode = Environment.BG_COLOR; env.environment.background_color = Color(.42,.55,.42)
	env.environment.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; env.environment.ambient_light_color = Color(.6,.7,.9); env.environment.ambient_light_energy = .32
	env.environment.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	w.add_child(env)
	var sun := DirectionalLight3D.new(); sun.rotation = Vector3(-.8, .5, 0); sun.light_energy = .62; sun.shadow_enabled = true; w.add_child(sun)
	var fl := MeshInstance3D.new(); fl.mesh = PlaneMesh.new(); fl.mesh.size = Vector2(40,40); fl.material_override = Player.plain("fl", Color(.35,.5,.3)); w.add_child(fl)
	var cam := Camera3D.new(); cam.fov = 24; w.add_child(cam)
	await process_frame
	for i in range(1, a.size()):
		var n: String = a[i]
		var ks: Array; var ts: Array; var role := Player.Role.BATTER; var yaw := -PI * .5; var tc := .2; var gap := 1.75
		var b := Vector3.INF
		match n:
			"stance": ks = Moves.stance; ts = [0.0, .35, 0, 0, 0, 0]
			"lift": ks = Moves.backlift; ts = [0, .15, .3, .42]
			"bowl": ks = Moves.bowl; ts = [0, .16, .32, .44, .5, .56, .66, .8, .96, 1.18]; role = Player.Role.BOWLER; yaw = PI*.5; gap = 1.2
			"bowlf": ks = Moves.bowl; ts = [.16, .32, .44, .5, .56, .66, .8, .96]; role = Player.Role.BOWLER; yaw = PI; gap = 1.2
			"field": ks = Moves.fielder_pick; ts = [0, .12, .25, .42, .9]; role = Player.Role.FIELDER; yaw = .5
			"keep": ks = Moves.keeper_take; ts = [0, .16, .3, 1]; role = Player.Role.KEEPER; yaw = .3
			"ump": ks = Moves.umpire_six; ts = [0, .25, .5]; role = Player.Role.UMPIRE; yaw = 0
			"cheer": ks = Moves.cheer; ts = [0, .12, .25, .5, 1.1]; role = Player.Role.BOWLER; yaw = .3
			_:
				var bs := {"drive": Vector3(.72,.32,.42), "loft": Vector3(.72,.45,.38), "defend": Vector3(.6,.5,.38), "cut": Vector3(.12,.85,.98), "pull": Vector3(.45,1.15,.5), "flick": Vector3(.5,.5,.14)}
				b = bs[n]; ks = Moves.shot(n, b, tc, {"drive": 15., "loft": 0., "defend": 0., "cut": 80., "pull": -80., "flick": -60.}[n], n == "loft")
				ts = [0, .11, .16, tc, tc + .06, tc + .11, tc + .32, tc+1.0]
		for view in 2:
			var list := []
			for k in ts.size():
				var p := Player.make(role, "herons" if role == Player.Role.BATTER else ("umpire" if role == Player.Role.UMPIRE else "kites"), k % 4 if n == "tones" else 0); w.add_child(p); list.append(p)
				p.rotation.y = yaw + (0.0 if view == 0 else PI * .5)
				p.set_process(false)
				var v := Poser.sample(ks, ts[k]); p.poser.solve(v); p.poser.apply()
				p.position.x = (k - (ts.size() - 1) * .5) * gap
				if role == Player.Role.BOWLER and n.begins_with("bowl"): p.position -= p.basis * Vector3(0, 0, Poser.get3(v, "hip").z)
				if p.bat: p.bat.transform = p.poser.bat_xf
				if b != Vector3.INF and k == 3:
					var s := MeshInstance3D.new(); s.mesh = SphereMesh.new(); s.mesh.radius = .036; s.mesh.height = .072; s.material_override = Player.plain("ball", Color.RED); p.add_child(s); s.position = b
			var wd := maxf(ts.size() * gap, 6.0)
			var dist := wd * .5 / tan(deg_to_rad(12.)) * 720. / 1600. * 1.02
			cam.look_at_from_position(Vector3(0, 1.6, dist), Vector3(0, 1.0, 0))
			for f in 3: await process_frame
			root.get_texture().get_image().save_png("%s/%s_%d.png" % [a[0], n, view])
			for p in list: p.free()
	quit()
