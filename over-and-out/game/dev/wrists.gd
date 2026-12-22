extends SceneTree
# Prints how far each wrist is bent, in degrees, through the stances and shots. A relaxed wrist stays under about 35.
func _initialize():
	Moves.setup(); var body := Cricketer.build({}, "far"); root.add_child(body); var p := Poser.new(body.find_children("*", "Skeleton3D", true, false)[0]); p.uses_bat = true
	var bz := {"drive": Vector3(.72, .32, .42), "loft": Vector3(.66, .36, .36), "pull": Vector3(.5, 1.1, .5), "cut": Vector3(.2, .8, .9), "flick": Vector3(.6, .4, .1)}
	var sets := {"tap": Moves.stance_tap, "held up": Moves.stance, "lift": Moves.backlift}
	for k in bz: sets[k] = Moves.shot(k, bz[k], 0.34, {"pull": -80.0, "cut": 85.0, "flick": -50.0}.get(k, 10.0), k == "loft")
	sets["back drv"] = Moves.shot("drive", Vector3(0, .9, .35), 0.34, 15.0, false, true); sets["back flk"] = Moves.shot("flick", Vector3(0, .9, .25), 0.34, -50.0, false, true); sets["defend"] = Moves.shot("defend", Vector3(.5, .4, .35), 0.34, 0.0, false)
	sets["wide drv"] = Moves.shot("drive", Vector3(.7, .3, .75), 0.34, 40.0, false); sets["low"] = Moves.shot("drive", Vector3(.75, .1, .3), 0.34, 0.0, false)
	for k in sets:
		var line := "%-8s" % k
		for t in ([0.0, 0.44] if k in ["tap", "held up", "lift"] else [0.0, 0.06, 0.12, 0.17, 0.22, 0.27, 0.31, 0.34, 0.40, 0.45, 0.55, 0.66]):
			p.solve(Poser.sample(sets[k], t)); line += "  %.2f" % t
			for s in Poser.SIDES:
				var fore: Vector3 = (p.at["hand_" + s] - p.at["lowerarm_" + s]).normalized(); var h: Basis = p.turn["hand_" + s] * p.hand_rest[s]
				var hold := p.bat_xf.origin - p.bat_xf.basis.y * (0.0 if s == "l" else Poser.HANDS_APART); var gap: float = absf((p.at["hand_" + s] as Vector3).distance_to(hold) - Vector2(p._palm(s), Poser.PALM_DEEP).length())
				line += " %s %3.0f v%.0f s%.0f%s" % [s, rad_to_deg(fore.angle_to(h.z)), rad_to_deg(p.vee[s]), rad_to_deg(p.slant[s]), "" if gap < 0.012 else "(OFF %.0f cm)" % (gap * 100)]
		print(line)
	var bat: Node3D = load("res://models/bat.glb").instantiate(); root.add_child(bat); var m: MeshInstance3D = bat.find_children("*", "MeshInstance3D", true, false)[0]
	for t in [0.0, 0.44]:
		p.solve(Poser.sample(Moves.stance_tap, t)); var low := 9.0
		for v in m.mesh.get_faces(): low = minf(low, (p.bat_xf * v).y)
		print("tap: lowest point of the bat %.0f cm off the ground at %.2f" % [low * 100, t])
	quit()
