extends SceneTree
# Prints how far each wrist is bent, in degrees, through the stances and shots. A relaxed wrist stays under about 35.
func _initialize():
	Moves.setup(); var body := Cricketer.build({}, "far"); root.add_child(body); var p := Poser.new(body.find_children("*", "Skeleton3D", true, false)[0]); p.uses_bat = true
	var bz := {"drive": Vector3(.72, .32, .42), "loft": Vector3(.66, .36, .36), "pull": Vector3(.5, 1.1, .5), "cut": Vector3(.2, .8, .9), "flick": Vector3(.6, .4, .1)}
	var sets := {"tap": Moves.stance_tap, "held up": Moves.stance, "lift": Moves.backlift}
	for k in bz: sets[k] = Moves.shot(k, bz[k], 0.34, 15.0, k == "loft")
	for k in sets:
		var line := "%-8s" % k
		for t in ([0.0, 0.44] if k in ["tap", "held up", "lift"] else [0.0, 0.17, 0.34, 0.45, 0.66]):
			p.solve(Poser.sample(sets[k], t)); line += "  %.2f" % t
			for s in Poser.SIDES:
				var fore: Vector3 = (p.at["hand_" + s] - p.at["lowerarm_" + s]).normalized(); var h: Basis = p.turn["hand_" + s] * p.hand_rest[s]
				line += " %s %3.0f (side %3.0f, palm %3.0f)" % [s, rad_to_deg(fore.angle_to(h.z)), rad_to_deg(asin(fore.dot(h.x))), rad_to_deg(asin(fore.dot(h.y)))]
		print(line)
	quit()
