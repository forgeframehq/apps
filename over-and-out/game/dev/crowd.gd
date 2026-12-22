extends SceneTree
# Paints the crowd: rows of seated people made from the game's own bodies, 4 m to a strip. --script res://dev/crowd.gd -- out.png
const COLS := 3; const ROWS := 10; const CELL := Vector2i(341, 102); const WIDE := 4.0
func _initialize():
	Moves.setup(); var rng := RandomNumberGenerator.new(); rng.seed = 77
	var vp := SubViewport.new(); vp.size = CELL * 2; vp.transparent_bg = true; vp.own_world_3d = true; vp.msaa_3d = Viewport.MSAA_4X; vp.render_target_update_mode = SubViewport.UPDATE_ALWAYS; root.add_child(vp)
	var w := Node3D.new(); vp.add_child(w); var cam := Camera3D.new(); vp.add_child(cam); cam.projection = Camera3D.PROJECTION_ORTHOGONAL; cam.size = WIDE * CELL.y / CELL.x; cam.look_at_from_position(Vector3(0, 1.76, 8), Vector3(0, 1.36, 0))
	var e := WorldEnvironment.new(); e.environment = Environment.new(); e.environment.background_mode = Environment.BG_COLOR; e.environment.background_color = Color(0, 0, 0, 0); e.environment.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; e.environment.ambient_light_color = Color(0.75, 0.80, 0.92); e.environment.ambient_light_energy = 0.62; w.add_child(e)
	var s := DirectionalLight3D.new(); s.rotation = Vector3(-0.95, 0.5, 0); s.light_energy = 0.75; s.light_color = Color(1, 0.95, 0.86); w.add_child(s)
	var tops := [["234f94", 26], ["2c62ab", 14], ["1c3a6c", 10], ["d9a92f", 10], ["7a1f30", 10], ["c9cdd0", 10], ["2b2f36", 8], ["8b9098", 5], ["a9502f", 5], ["c98a3c", 4], ["3d5a4a", 4], ["7d6a92", 2]]
	var sheet := Image.create(CELL.x * COLS + 1, CELL.y * ROWS + 4, false, Image.FORMAT_RGBA8); await process_frame
	for i in COLS * ROWS:
		var made: Array[Node] = []; var n := 8
		for k in n:
			if rng.randf() < 0.05: continue
			var p := load("res://dev/body.gd").make(rng.randi() % 3); w.add_child(p); p.set_process(false); made.append(p)
			p.position = Vector3((k + 0.5) / n * WIDE - WIDE / 2 + rng.randf_range(-0.05, 0.05), rng.randf_range(-0.06, 0.05), rng.randf_range(-0.1, 0.1)); p.rotation.y = rng.randf_range(-0.35, 0.35); p.scale = Vector3.ONE * rng.randf_range(0.93, 1.03)
			var lh := [0.16, 0.95, 0.34]; var rh := [-0.16, 0.95, 0.34]; var q := rng.randf()
			if q < 0.14: lh = [0.30, 1.95, 0.10]; rh = [-0.30, 1.95, 0.10]
			elif q < 0.26: lh = [0.05, 1.34, 0.34]; rh = [-0.05, 1.34, 0.34]
			elif q < 0.34: rh = [-0.28, 1.98, 0.12]
			elif q < 0.52: lh = [0.10, 1.12, 0.30]; rh = [-0.13, 1.08, 0.32]
			p.poser.solve(Poser.sample(Poser.keys([[0.0, {"hip": [0, 0, 0], "chest": [rng.randf_range(-14, 14), rng.randf_range(0, 14), rng.randf_range(-5, 5)], "head": [rng.randf_range(-25, 25), rng.randf_range(-6, 10), 0], "lh": lh, "rh": rh}]]), 0.0)); p.poser.apply()
			var pick := rng.randi_range(0, 107); var col := Color.WHITE
			for t in tops:
				pick -= t[1]
				if pick < 0: col = Color(t[0]); break
			for m: MeshInstance3D in p.find_children("*", "MeshInstance3D", true, false):
				if m.name in ["Shirt", "Trousers"]:
					var mat := StandardMaterial3D.new(); mat.albedo_color = col.darkened(rng.randf() * 0.2) if m.name == "Shirt" else Color("23262d"); mat.vertex_color_use_as_albedo = true; mat.roughness = 1.0; m.set_surface_override_material(0, mat)
				if m.name == "Hair" and rng.randf() < 0.3:
					var mat := StandardMaterial3D.new(); mat.albedo_color = [Color("1d355f"), Color("c9a03a"), Color("d8d8d4"), Color("5e1a28")][rng.randi() % 4]; m.set_surface_override_material(0, mat)
		for f in 3: await process_frame
		var im := vp.get_texture().get_image(); im.convert(Image.FORMAT_RGBA8); im.resize(CELL.x, CELL.y, Image.INTERPOLATE_LANCZOS)
		sheet.blit_rect(im, Rect2i(Vector2i.ZERO, CELL), Vector2i(i % COLS * CELL.x, i / COLS * CELL.y))
		for p in made: p.free()
	sheet.fix_alpha_edges(); sheet.save_png(OS.get_cmdline_user_args()[0]); quit()
