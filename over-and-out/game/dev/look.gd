extends SceneTree
# Pictures of a model: godot --path game --script res://dev/look.gd -- out.png [clip] [time]
func _initialize():
	var a := OS.get_cmdline_user_args()
	var w := Node3D.new(); root.add_child(w)
	var env := WorldEnvironment.new(); env.environment = Environment.new()
	env.environment.background_mode = Environment.BG_COLOR; env.environment.background_color = Color(.45,.6,.75)
	env.environment.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; env.environment.ambient_light_color = Color(.6,.7,.9); env.environment.ambient_light_energy = .6
	w.add_child(env)
	var sun := DirectionalLight3D.new(); sun.rotation = Vector3(-.8, .6, 0); sun.light_energy = 1.4; sun.shadow_enabled = true; w.add_child(sun)
	var cam := Camera3D.new(); cam.fov = 28; w.add_child(cam); cam.look_at_from_position(Vector3(0,1.1,6.4), Vector3(0,.93,0))
	var hide := [["Helmet","Pad","BatGloves","KeeperGloves"],["Helmet","Pad","BatGloves","KeeperGloves","Cap"],["Cap","KeeperGloves"],["Cap","KeeperGloves"],["Pad","BatGloves","KeeperGloves","Cap","Helmet"]]
	for i in 5:
		var p: Node3D = load("res://models/player.glb").instantiate(); w.add_child(p)
		p.position.x = (i - 2) * 1.15; p.rotation.y = [0.3, PI*.75, 0.2, PI * .5, 0.0][i]
		for m in p.find_children("*", "MeshInstance3D"):
			for h in hide[i]:
				if m.name.begins_with(h): m.visible = false
		if a.size() > 1:
			var ap: AnimationPlayer = p.find_children("*","AnimationPlayer")[0]
			if i == 0: print(ap.get_animation_list())
			ap.play(a[1]); ap.seek(float(a[2]) + i * .12, true); ap.pause()
	for i in 4: await process_frame
	root.get_texture().get_image().save_png(a[0])
	if a.size() <= 1:
		cam.fov = 7
		for k in 2:
			cam.look_at_from_position(Vector3([0.0, 2.3][k],1.6,6.4), Vector3([0.0, 2.3][k],1.62,0)); 
			for i in 2: await process_frame
			root.get_texture().get_image().save_png(a[0].replace(".png", "_face%d.png" % k))
	quit()
