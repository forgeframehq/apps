extends SceneTree
# Plays a movement captured from video on the batter, on a plain backdrop.
# SHOT=straight_drive (a name in dev/capture) godot --script res://dev/shot.gd -- outdir view[,view] frame[,frame...] | first last [step]     (views: clip, behind, front, hands on a plain backdrop; game, gamefront in the ground; gamewide, gamezoom from the game's camera with everyone there: run at --fixed-fps 72 / step; FROM and TO limit what is drawn)
const FULL := {"wear": ["Shoes", "Helmet", "Pads", "BatGloves"]}
const Studio := preload("res://dev/parts.gd")
var w: Node3D
func _v(a: Array) -> Vector3: return Vector3(a[0], a[1], a[2])
func _light() -> void:
	var e := Environment.new(); e.background_mode = Environment.BG_COLOR; e.background_color = Color("8fa3b8"); e.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; e.ambient_light_color = Color("dfe6f2"); e.ambient_light_energy = 0.30; e.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	var we := WorldEnvironment.new(); we.environment = e; w.add_child(we)
	for a in [[Vector3(-48, 28, 0), 0.50, Color("fff3e4"), true], [Vector3(-20, 200, 0), 0.30, Color("cfe0ff"), false]]:
		var l := DirectionalLight3D.new(); l.rotation_degrees = a[0]; l.light_energy = a[1]; l.light_color = a[2]; l.shadow_enabled = a[3]; l.directional_shadow_max_distance = 14; l.shadow_opacity = 0.7; l.shadow_bias = 0.04; l.shadow_normal_bias = 1.2; w.add_child(l)
	var f := MeshInstance3D.new(); var pm := PlaneMesh.new(); pm.size = Vector2(60, 60); f.mesh = pm; var fm := StandardMaterial3D.new(); fm.albedo_color = Color("35502f"); fm.roughness = 1; f.material_override = fm; w.add_child(f)
func _initialize() -> void:
	var a := OS.get_cmdline_user_args(); var out: String = a[0]; var views := a[1].split(",")
	var shot := OS.get_environment("SHOT") if OS.has_environment("SHOT") else "cover_drive"
	var D: Array = JSON.parse_string(FileAccess.get_file_as_string("res://dev/capture/%s.json" % shot)); var C: Dictionary = JSON.parse_string(FileAccess.get_file_as_string("res://dev/capture/%s_view.json" % shot))
	Moves.setup(); w = Node3D.new(); root.add_child(w); var place := Transform3D.IDENTITY; var stadium := views[0].begins_with("game")
	if stadium: w.add_child(Ground.new()); place = Transform3D(Basis(Vector3.UP, -PI / 2), Vector3(0.55, 0, -8.8))
	else: _light()
	root.msaa_3d = Viewport.MSAA_4X; await process_frame
	var k: Dictionary = Studio.HERON.duplicate(); k.merge(FULL); var body := Cricketer.build(k, "near"); w.add_child(body); body.transform = place; var sk: Skeleton3D = body.find_children("*", "Skeleton3D", true, false)[0]
	var p := Poser.new(sk); p.uses_bat = true; p.elbow_keep = 10.0; p.reach = 0.62
	for s in Poser.SIDES: p.hold_handle(s)
	var bat: Node3D = load("res://models/bat.glb").instantiate(); body.add_child(bat)
	for m: MeshInstance3D in bat.find_children("*", "MeshInstance3D", true, false):
		var wm := StandardMaterial3D.new(); wm.albedo_texture = load("res://art/willow.png"); m.set_surface_override_material(0, wm); m.set_surface_override_material(1, Player.plain("g", Color("f6c945")))
	var ball := MeshInstance3D.new(); var sm := SphereMesh.new(); sm.radius = 0.036; sm.height = 0.072; ball.mesh = sm; var bm := StandardMaterial3D.new(); bm.albedo_color = Color("f4f2ea") if stadium else Color("8e1b1b"); bm.roughness = 0.35; ball.material_override = bm; w.add_child(ball)
	var cam := Camera3D.new(); w.add_child(cam); cam.current = true; cam.far = 900
	var list := []
	if a[2].contains(",") or a.size() < 4:
		for x in a[2].split(","): list.append(float(x))
	else:
		var x := float(a[2])
		while x <= float(a[3]) + 0.001:
			list.append(x); x += float(a[4]) if a.size() > 4 else 1.0
	var hit := Vector3.ZERO
	var v0 := [null]; var track := []
	var crew := {}               # the others, for the game's own camera: see wide and zoom
	if stadium and views[0].begins_with("gamewide") or views[0].begins_with("gamezoom"):
		for c in [["umpire", Player.Role.UMPIRE, "umpire", 0, Vector3(0.35, 0, 12.4), PI, Moves.umpire_still], ["partner", Player.Role.BATTER, "herons", 1, Vector3(2.5, 0, 9.4), PI + 0.20, Moves.partner_wait],
				["keeper", Player.Role.KEEPER, "embers", 1, Vector3(-0.75, 0, -15.5), 0.0, Moves.keeper_ready], ["slip", Player.Role.FIELDER, "embers", 2, Vector3(-3.0, 0, -15.9), 0.12, Moves.fielder_ready], ["bowler", Player.Role.BOWLER, "embers", 10, Vector3(-0.62, 0, 20), PI, []]]:
			var pl := Player.make(c[1], c[2], c[3], c[0] in ["bowler", "umpire", "partner"]); w.add_child(pl); pl.roams = false; pl.position = c[4]; pl.rotation.y = c[5]; crew[c[0]] = pl
			if c[6].size() > 0: pl.perform(c[6], 0.0, 1.0, 0.0)
		crew["bowler"].poser.solve(Poser.sample(Moves.bowl, Moves.REL)); var arm: Dictionary = crew["bowler"].poser.at
		crew["from"] = Vector3(-0.62, 0, 8.95) + Basis(Vector3.UP, PI) * ((arm["hand_r"] as Vector3) + ((arm["hand_r"] as Vector3) - arm["lowerarm_r"]).normalized() * 0.10)
	var away: float = {"cover_drive": 0.62, "straight_drive": 0.155}.get(shot, 0.3)
	var leapt := false; var first := float(OS.get_environment("FROM")) if OS.has_environment("FROM") else -9999.0; var final := float(OS.get_environment("TO")) if OS.has_environment("TO") else 9999.0
	var even := []
	var pose := func(fr: float) -> void:
		var i := clampi(int(fr) - 1, 0, D.size() - 1); var j := mini(i + 1, D.size() - 1); var u := clampf(fr - 1.0 - i, 0.0, 1.0); var o := {}
		for n in D[i]:
			var q := []
			for c in D[i][n].size(): q.append(lerpf(D[i][n][c], D[j][n][c], u))
			o[n] = q
		var v: PackedFloat32Array = Poser.keys([[0.0, {}]])[0][1]
		for n in ["hip", "hipr", "chest", "head", "lf", "rf", "grip", "toe", "face"]: Poser.put(v, n, o[n])
		p.pole_l = _v(o["pl"]).normalized(); p.pole_r = _v(o["pr"]).normalized()
		p.knees = {"l": _v(o["kl"]).normalized(), "r": _v(o["kr"]).normalized()}
		if not even.is_empty():
			for side in Poser.SIDES:
				var sum := [0.0, 0.0, 0.0]; var tot := 0.0
				for q in range(maxi(0, i - 12), mini(even.size(), i + 13)):
					var wt := exp(-pow((q + 1.0 - fr) / 4.5, 2.0) * 0.5); tot += wt
					for c in 3: sum[c] += even[q][side][c] * wt
				p.settle[side] = [sum[0] / tot, sum[1] / tot, sum[2] / tot]
		p.solve(v)
		# our batter's shoulders are not exactly where the filmed ones are: carry the bat by the same amount
		var mid: Vector3 = ((p.at["upperarm_l"] as Vector3) + p.at["upperarm_r"]) * 0.5; var by := (mid - _v(o["sh"])) * 0.35
		Poser.put(v, "grip", [o["grip"][0] + by.x, o["grip"][1] + by.y, o["grip"][2] + by.z]); p.solve(v); v0[0] = v; p.apply(); bat.transform = p.bat_xf
	if a[1] == "faces":          # how comfortable the wrists are with the bat turned a little about its own length
		for f in range(1, D.size() + 1, 6):
			var line := "%d" % f; var was: Array = D[f - 1]["face"]
			for dg in [-60, -40, -20, 0, 20, 40, 60]:
				var fc := _v(was).rotated(_v(D[f - 1]["toe"]).normalized(), deg_to_rad(dg)); D[f - 1]["face"] = [fc.x, fc.y, fc.z]; pose.call(float(f)); line += " %.1f" % p.strain
			D[f - 1]["face"] = was; print(line)
		quit(); return
	var picks := []               # settle the grips and elbows for the whole shot first, then even them out so that nothing snaps
	for f in D.size(): pose.call(f + 1.0); picks.append(p.chose.duplicate(true))
	even.assign(picks)
	var contact: float = C.get("contact", 68.0); pose.call(contact); hit = bat.transform * Vector3(0, -Moves.SWEET, 0.055)
	print("contact ", hit)
	for fr: float in list:
		pose.call(fr)
		var dt := fr - contact; ball.visible = absf(dt) < 40.0
		ball.position = hit + (Vector3(-0.095 * dt, 0, 0) if dt <= 0 else Vector3(0.115 * dt, 0.004 * dt, 0.085 * dt))
		if dt <= 0: ball.position.y = maxf(0.036, hit.y + 0.012 * dt)
		print("f%d strain %.1f bat short by %.3f toe y %.2f slant %.2f %.2f" % [int(fr), p.strain, (p.bat_xf.origin - Poser.get3(v0[0], "grip")).length(), (bat.transform * Vector3(0, -0.8, 0)).y, p.slant["l"], p.slant["r"]])
		if stadium:                  # a real ball: 30 m/s in, pitching 5 m in front, then along the ground through cover
			var t := dt / 72.0; ball.visible = t > -0.62; var pitch := Vector3(hit.x + 5.0, 0.036, hit.z - 0.12)
			if t < -0.17: var q := (t + 0.62) / 0.45; ball.position = (place.affine_inverse() * (crew["from"] as Vector3) if crew.has("from") else Vector3(18.0, 2.1, 0.9)).lerp(pitch, q) + Vector3(0, 1.4 * q * (1.0 - q), 0)
			elif t < 0.0: var q := (t + 0.17) / 0.17; ball.position = pitch.lerp(hit, q) + Vector3(0, 0.3 * q * (1.0 - q), 0)
			else: ball.position = hit + Vector3(cos(away), 0.03, sin(away)) * 27.0 * t; ball.position.y = maxf(0.036, ball.position.y - 2.0 * t * t)
			ball.position = place * ball.position
			if crew.has("bowler"):
				var bw: Player = crew["bowler"]; var go := -0.62 - Moves.REL
				if t < go: bw.run_clip("Sprint", 0.9, 0.25); bw.position = Vector3(-0.62, 0, 8.95 + 3.05 + 5.4 * (go - t))
				elif not leapt: leapt = true; bw.perform(Moves.bowl, 0.0, 1.0, 0.14); bw._from["hip"] += Vector3(0, 0, -3.05); bw.position = Vector3(-0.62, 0, 8.95)
				if t < -0.62 and t > go + 0.12: ball.visible = true; ball.position = bw.to_global((bw.poser.at["hand_r"] as Vector3) + ((bw.poser.at["hand_r"] as Vector3) - bw.poser.at["lowerarm_r"]).normalized() * 0.10)
			RenderingServer.render_loop_enabled = fr >= first and fr <= final
			if fr > final: break
		if a.size() > 5: track.append([fr, p.at["hand_l"], p.at["hand_r"], p.at["lowerarm_l"], p.at["lowerarm_r"], p.at["calf_l"], p.at["calf_r"], p.at["foot_l"], p.at["foot_r"], p.at["head"], p.bat_xf * Vector3(0, -0.8, 0)])
		for view in views:
			match view:
				"clip": cam.fov = 19.0; cam.look_at_from_position(Vector3(-C["off"][0], 0.96 + C["dy"], 7.0 - C["off"][2]), Vector3(-C["off"][0], 0.96 + C["dy"], 0))
				"behind": cam.fov = 30; cam.look_at_from_position(Vector3(-4.6, 1.75, 0.7), Vector3(0.6, 0.95, 0.1))
				"front": cam.fov = 27; cam.look_at_from_position(Vector3(4.2, 1.5, 3.0), Vector3(0.05, 0.98, 0.1))
				"none": continue
				"game": cam.fov = 21; cam.look_at_from_position(Vector3(0.02, 1.62, -17.3), Vector3(0.30, 1.02, -8.8))
				"gamewide", "gamezoom":      # the game's one camera: high and far behind the bowler's end, looking down the pitch
					var eye := Vector3(0.0, 11.0, 58.0); cam.fov = 7.2 if view == "gamewide" else 3.0
					cam.look_at_from_position(eye, Vector3(0.0, 0.0, -1.6) if view == "gamewide" else Vector3(0.0, 1.1, -8.8))
				"gamefront": cam.fov = 25; cam.look_at_from_position(place * Vector3(4.6, 1.35, 3.2), place * Vector3(0.1, 1.05, 0.15))
				"hands": cam.fov = 17; cam.look_at_from_position(p.bat_xf.origin + Vector3(.5, .35, 1.6), p.bat_xf.origin + p.bat_xf.basis.y * -.05)
			for q in (1 if stadium and views.size() == 1 and fr != list[0] else 2): await process_frame
			if stadium and not RenderingServer.render_loop_enabled: continue
			root.get_texture().get_image().save_jpg("%s/%s_%04d.jpg" % [out, view, roundi(fr * 10) + (1000 if stadium else 0)], 0.94)
	for i in range(1, track.size() - 1):      # sudden changes of speed, in cm per frame
		for j in range(1, track[i].size()):
			var jerk: float = (track[i + 1][j] - 2.0 * track[i][j] + track[i - 1][j]).length() * 100.0
			if jerk > (3.0 if j < 10 else 8.0): print("jump at %d in %s: %.1f" % [track[i][0], ["", "hand_l", "hand_r", "elbow_l", "elbow_r", "knee_l", "knee_r", "ankle_l", "ankle_r", "head", "toe"][j], jerk])
	quit()
