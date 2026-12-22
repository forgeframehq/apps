extends SceneTree
# Pictures for the menus, made from the game's own players: --script res://dev/art.gd -- outdir
var w: Node3D; var vp: SubViewport; var cam: Camera3D
func man(role: int, kit: String, tone: int, ks: Array, t: float, at: Vector3, yaw: float) -> Player:
	var p := Player.make(role, kit, tone); w.add_child(p); p.set_process(false); p.position = at; p.rotation.y = yaw
	var v := Poser.sample(ks, t); p.poser.solve(v); p.poser.apply()
	if role == Player.Role.BOWLER: p.position -= p.basis * Vector3(0, 0, Poser.get3(v, "hip").z)
	if p.bat: p.bat.transform = p.poser.bat_xf
	return p
func ball(at: Vector3, r: float) -> void:
	var s := MeshInstance3D.new(); s.mesh = SphereMesh.new(); s.mesh.radius = r; s.mesh.height = r * 2; s.mesh.radial_segments = 64; s.mesh.rings = 32; s.material_override = load("res://scripts/match.gd").ball_skin(); s.position = at; s.rotation = Vector3(.5, .3, .9); w.add_child(s)
func shoot(name: String, size: Vector2i, from: Vector3, to: Vector3, fov: float) -> void:
	vp.size = size; cam.fov = fov; cam.look_at_from_position(from, to)
	for i in 4: await process_frame
	vp.get_texture().get_image().save_png("%s/%s.png" % [OS.get_cmdline_user_args()[0], name])
	for c in w.get_children(): if c is Player or c is MeshInstance3D: c.free()
func _initialize():
	Moves.setup(); vp = SubViewport.new(); vp.transparent_bg = true; vp.own_world_3d = true; vp.msaa_3d = Viewport.MSAA_8X; vp.render_target_update_mode = SubViewport.UPDATE_ALWAYS; root.add_child(vp)
	w = Node3D.new(); vp.add_child(w); cam = Camera3D.new(); vp.add_child(cam)
	var e := WorldEnvironment.new(); e.environment = Environment.new(); e.environment.background_mode = Environment.BG_COLOR; e.environment.background_color = Color(0, 0, 0, 0); e.environment.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; e.environment.ambient_light_color = Color(.62, .72, .95); e.environment.ambient_light_energy = .26; e.environment.tonemap_mode = Environment.TONE_MAPPER_FILMIC; w.add_child(e)
	for l in [[Vector3(-.6, .7, 0), .55, Color(1, .95, .85)], [Vector3(-.3, 3.6, 0), .5, Color(1, .8, .45)]]:
		var s := DirectionalLight3D.new(); s.rotation = l[0]; s.light_energy = l[1]; s.light_color = l[2]; s.shadow_enabled = true; w.add_child(s)
	await process_frame
	var tc := .2
	man(Player.Role.BATTER, "herons", 0, Moves.shot("loft", Vector3(.72, .45, .38), tc, 10., true), tc + .13, Vector3(.42, 0, 0), -.35)
	man(Player.Role.BOWLER, "kites", 1, Moves.bowl, .53, Vector3(-1.12, 0, -.5), .55)
	ball(Vector3(-.10, 1.72, 1.0), .13)
	await shoot("title", Vector2i(1520, 860), Vector3(0, 1.15, 6.2), Vector3(0, 1.10, 0), 20.5)
	man(Player.Role.BATTER, "herons", 0, Moves.shot("drive", Vector3(.72, .32, .42), tc, 15., false), tc + .02, Vector3.ZERO, -.75); ball(Vector3(-.60, .30, 1.0), .075)
	await shoot("tile_bat", Vector2i(800, 472), Vector3(0, 1.0, 6.2), Vector3(.02, .88, 0), 18.)
	man(Player.Role.BOWLER, "kites", 1, Moves.bowl, .53, Vector3(0, 0, 0), .75)
	await shoot("tile_ball", Vector2i(800, 472), Vector3(0, 1.0, 6.2), Vector3(.02, 1.08, 0), 21.)
	quit()
