extends SceneTree
# Close-ups in the real ground: --script res://dev/stills.gd -- outdir
func _initialize():
	var out: String = OS.get_cmdline_user_args()[0]; Moves.setup()
	var w := Node3D.new(); root.add_child(w); var g := Ground.new(); w.add_child(g)
	var cam := Camera3D.new(); cam.far = 900; w.add_child(cam); cam.current = true
	await process_frame
	var G0 := Vector3(0.36, 0, -8.80); var bz := {"drive": Vector3(.72,.32,.42), "pull": Vector3(.45,1.15,.5), "cut": Vector3(.12,.85,.98)}
	var jobs := [["stance", 0, 0.0, Vector3(-1.7,1.35,3.6)], ["drive", 0, 0.2, Vector3(-2.4,1.3,3.4)], ["drivefin", 0, 0.55, Vector3(-2.2,1.4,3.6)], ["pull", 0, 0.32, Vector3(-1.6,1.4,3.9)], ["cut", 0, .2, Vector3(-3.6,1.4,2.2)],
		["bowl", 1, 0.5, Vector3(2.6,1.3,-3.6)], ["rel", 1, 0.56, Vector3(-1.4,1.3,-4.2)], ["back", 0, 0.0, Vector3(0.6,1.5,-4.0)], ["otters", 0, 0.55, Vector3(-2.2,1.4,3.6), "otters"], ["embers", 1, 0.5, Vector3(2.6,1.3,-3.6), "embers"]]
	for j in jobs:
		var n: String = j[0]; var bowl: bool = j[1] == 1
		var p := Player.make(Player.Role.BOWLER if bowl else Player.Role.BATTER, j[4] if j.size() > 4 else ("kites" if bowl else "herons"), 1 if bowl else 0); w.add_child(p); p.set_process(false)
		p.position = G0; p.rotation.y = PI if bowl else -PI / 2
		var ks: Array = Moves.bowl if bowl else (Moves.stance if n in ["stance", "back"] else Moves.shot("drive", bz["drive"], 0.2, 15.0, false) if n == "otters" else Moves.shot(n.replace("fin", ""), bz[n.replace("fin", "")], 0.2, {"drive": 15.0, "pull": -80.0, "cut": 80.0}[n.replace("fin", "")], false))
		var v := Poser.sample(ks, j[2]); p.poser.solve(v); p.poser.apply()
		if bowl: p.position -= p.basis * Vector3(0, 0, Poser.get3(v, "hip").z)
		if p.bat: p.bat.transform = p.poser.bat_xf
		cam.fov = 36; cam.look_at_from_position(p.position + j[3], p.position + Vector3(0, 1.0, 0))
		for f in 4: await process_frame
		root.get_texture().get_image().save_jpg("%s/%s.jpg" % [out, n], 0.93); p.free()
	quit()
