extends SceneTree
# The studio: players and items on a plain backdrop. --script res://dev/parts.gd -- outdir set
const HERON := {"shirt": Color("1660b8"), "side": Color("0f3f86"), "trim": Color("ffd23c"), "trousers": Color("1660b8"), "gear": Color("16305c"), "gear_trim": Color("f6c945"), "pads": Color("1d3870"), "shoe_mark": Color("1660b8"), "cap": Color("16305c"), "word": "HERONS", "name": "ADEBO", "number": 63, "tone": 3}
const FULL := {"wear": ["Shoes", "Helmet", "Pads", "BatGloves"]}
var w: Node3D
var cam: Camera3D
func _light():
	var e := Environment.new(); e.background_mode = Environment.BG_COLOR; e.background_color = Color("5b626c"); e.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR; e.ambient_light_color = Color("cdd8ea"); e.ambient_light_energy = 0.38; e.tonemap_mode = Environment.TONE_MAPPER_FILMIC
	var we := WorldEnvironment.new(); we.environment = e; w.add_child(we)
	for a in [[Vector3(-40, -35, 0), 0.80, Color("fff3e4"), true], [Vector3(-20, 140, 0), 0.28, Color("bfd4ff"), false]]:
		var l := DirectionalLight3D.new(); l.rotation_degrees = a[0]; l.light_energy = a[1]; l.light_color = a[2]; l.shadow_enabled = a[3]; l.directional_shadow_max_distance = 12; l.shadow_opacity = 0.8; l.shadow_bias = 0.04; l.shadow_normal_bias = 1.2; w.add_child(l)
	var f := MeshInstance3D.new(); var pm := PlaneMesh.new(); pm.size = Vector2(30, 30); f.mesh = pm; var fm := StandardMaterial3D.new(); fm.albedo_color = Color("3c424b"); fm.roughness = 1; f.material_override = fm; w.add_child(f)
func _anim(list: Array, tag := "", from := Vector3(-4.6, 1.5, -0.6)) -> Array:                            # as seen by the batting camera: from behind the batter's own right
	var out := []
	for i in list.size(): out.append(["%s_%d" % [tag if tag != "" else ("a" if list[0].begins_with("stance") else "w"), i], FULL, list[i], from, Vector3(0.1, 1.0, .1), 29])
	return out
func _who(role: int, kit: String, who: int, more := {}) -> Dictionary:
	var k := Player.look(role as Player.Role, kit, who); k.merge(more, true); return k
func _initialize():
	var a := OS.get_cmdline_user_args(); var out: String = a[0]; var want: String = a[1]; Moves.setup(); w = Node3D.new(); root.add_child(w); _light(); cam = Camera3D.new(); w.add_child(cam); cam.current = true
	root.msaa_3d = Viewport.MSAA_4X; await process_frame
	var F := Vector3(0, .95, 4.4); var sets := {
		"body": [["b_front", {}, "", F], ["b_side", {}, "", Vector3(4.4, .95, 0)], ["b_back", {}, "", Vector3(0, .95, -4.4)], ["b_ready", {}, "stance", Vector3(-3.2, 1.0, 3.0)], ["b_readyback", {}, "stance", Vector3(3.2, 1.2, -3.2)], ["b_head", {}, "", Vector3(.35, 1.72, 1.1), Vector3(0, 1.66, 0), 22]],
		"kit": [["k_front", FULL, "", F], ["k_side", FULL, "", Vector3(4.4, .95, 0)], ["k_back", FULL, "", Vector3(0, .95, -4.4)], ["k_ready", FULL, "stance", Vector3(-3.2, 1.0, 3.0)], ["k_readyback", FULL, "stance", Vector3(3.2, 1.2, -3.2)], ["k_head", FULL, "", Vector3(.75, 1.75, 1.0), Vector3(0, 1.62, 0), 24]],
		"anim": _anim(["stance@0.4", "drive@0.05", "drive@0.2", "drive@0.31", "drive@0.6", "loft@0.2"]), "wide": _anim(["loft@0.31", "loft@0.6", "pull@0.2", "pull@0.5", "cut@0.2", "flick@0.32"]),
		"front": _anim(["drive@0.2", "drive@0.31", "drive@0.6", "loft@0.2", "loft@0.6", "pull@0.5"], "f", Vector3(3.4, 1.7, 2.6)), "top": _anim(["drive@0.31", "drive@0.45", "drive@0.6", "loft@0.6", "pull@0.2", "cut@0.5"], "t", Vector3(-1.4, 2.2, -3.6)),
		"team": [["t_1", _who(0, "herons", 0), "stance", Vector3(-3.0, 1.2, 3.2), Vector3(0, .9, .1), 27], ["t_2", _who(0, "embers", 4, {"left": true, "heavy": 0.8, "height": 1.03, "hair": "top"}), "stance", Vector3(3.0, 1.2, 3.2), Vector3(0, .9, .1), 27], ["t_3", _who(1, "kites", 10), "", Vector3(.6, 1.2, 4.3), Vector3(0, .93, 0), 27],
			["t_4", _who(2, "otters", 5), "", Vector3(.6, 1.2, 4.3), Vector3(0, .93, 0), 27], ["t_5", _who(4, "umpire", 0), "", Vector3(.6, 1.2, 4.3), Vector3(0, .93, 0), 27], ["t_6", _who(4, "umpire", 0), "", Vector3(.7, 1.75, 1.3), Vector3(0, 1.62, 0), 24]],
		"grip": [["g_1", FULL, "tap", Vector3(.15, .55, 1.3), null, 17], ["g_2", FULL, "tap", Vector3(1.35, .35, .2), null, 17], ["g_3", FULL, "tap", Vector3(-1.3, .3, .35), null, 17], ["g_4", FULL, "stance", Vector3(.15, .55, 1.3), null, 17], ["g_5", FULL, "stance", Vector3(1.35, .35, .3), null, 17], ["g_6", FULL, "stance", Vector3(-1.3, .5, .2), null, 17]],
		"pads": [["p_1", FULL, "tap", Vector3(-.6, .9, 2.6), Vector3(0, .5, .1), 24], ["p_2", FULL, "tap", Vector3(2.6, .9, .6), Vector3(0, .5, .1), 24], ["p_3", FULL, "stance", Vector3(1.9, .9, 1.9), Vector3(0, .5, .1), 24], ["p_4", FULL, "drive@0.31", Vector3(3.0, .9, 1.2), Vector3(.25, .5, .1), 27], ["p_5", FULL, "drive@0.31", Vector3(1.6, .9, 2.8), Vector3(.25, .5, .1), 27], ["p_6", FULL, "", Vector3(1.6, .8, 2.0), Vector3(0, .45, 0), 24]],
		"finish": _anim(["drive@0.4", "drive@0.56", "loft@0.45"], "f") + _anim(["loft@0.65"], "f_b") + _anim(["drive@0.56", "loft@0.65"], "f_c", Vector3(3.4, 1.7, 2.6)),
		"duo": [["d_1", _who(0, "herons", 0), "stance", Vector3(3.9, 1.2, 2.3), Vector3(0, .9, .1), 26], ["d_2", _who(0, "embers", 4, {"left": true, "heavy": 0.9, "height": 1.03, "hair": "top"}), "tap", Vector3(-3.9, 1.2, 2.3), Vector3(0, .9, .1), 26], ["d_3", _who(0, "herons", 0, {"wear": ["Shoes"]}), "", Vector3(.6, 1.72, 1.35), Vector3(0, 1.6, 0), 24], ["d_4", _who(0, "embers", 4, {"heavy": 0.9, "height": 1.03, "hair": "top", "wear": ["Shoes"]}), "", Vector3(-.6, 1.76, 1.35), Vector3(0, 1.64, 0), 24], ["d_5", _who(0, "embers", 4, {"left": true, "heavy": 0.9, "height": 1.03, "hair": "top"}), "tap", Vector3(-3.9, 1.3, 1.2), Vector3(-.1, 1.25, .1), 11], ["d_6", _who(0, "herons", 0), "tap", Vector3(3.9, 1.3, 1.2), Vector3(.1, 1.25, .1), 11]],
		"hands": [["h_1", FULL, "tap", Vector3(.15, .45, 1.0), null, 15], ["h_2", FULL, "tap", Vector3(1.0, .3, .5), null, 15], ["h_3", FULL, "tap", Vector3(-.7, .9, .5), null, 15], ["h_4", FULL, "stance", Vector3(.15, .45, 1.0), null, 15], ["h_5", FULL, "stance", Vector3(1.0, .3, .5), null, 15], ["h_6", FULL, "drive@0.2", Vector3(.6, .4, .9), null, 15]],
		"zoom": [["z_0", FULL, "stance", Vector3(-.5, 1.0, 1.2), Vector3(-.05, .9, 0), 20], ["z_1", FULL, "stance", Vector3(-1.9, 2.2, -.4), Vector3(0, 1.35, 0), 24], ["z_2", FULL, "stance", Vector3(-1.2, 1.5, 1.9), Vector3(0, 1.2, 0), 28], ["z_3", FULL, "tap", Vector3(1.6, 1.6, 1.4), Vector3(0, 1.2, 0), 28], ["z_4", FULL, "tap", Vector3(-.2, 1.3, 2.4), Vector3(0, .95, 0), 32]],
		"both": [["b_1", FULL, "tap", Vector3(-.6, 1.2, 4.6)], ["b_2", FULL, "tap", Vector3(4.5, 1.2, .8)], ["b_3", FULL, "tap", Vector3(-4.6, 1.5, -.3)], ["b_4", FULL, "stance", Vector3(-.6, 1.2, 4.6)], ["b_5", FULL, "stance", Vector3(4.5, 1.2, .8)], ["b_6", FULL, "stance", Vector3(-4.6, 1.5, -.3)]],
		"items": [["i_1", {"only": ["Helmet"]}, "", Vector3(.8, 1.85, 1.1), Vector3(0, 1.66, 0), 19], ["i_2", {"only": ["Pads"]}, "", Vector3(1.0, .8, 2.2), Vector3(0, .38, 0), 22], ["i_3", {"only": ["BatGloves"]}, "", Vector3(1.5, 1.5, 1.3), Vector3(.49, 1.04, .23), 13], ["i_4", {"only": ["Shoes"]}, "", Vector3(1.0, .5, 1.2), Vector3(0.02, .05, .05), 20], ["i_5", {"only": ["Cap"]}, "", Vector3(.8, 1.85, 1.1), Vector3(0, 1.72, 0), 17], ["i_6", {"only": []}, "stance", Vector3(-1.2, .3, 1.5), Vector3(.10, .98, .62), 34]],
		"heads": [["h_front", FULL, "", Vector3(0, 1.72, 1.4), Vector3(0, 1.62, 0), 22], ["h_side", FULL, "", Vector3(1.4, 1.72, 0.1), Vector3(0, 1.62, 0), 22], ["h_back", FULL, "", Vector3(0.5, 1.85, -1.3), Vector3(0, 1.62, 0), 22], ["h_cap", {"wear": ["Shoes", "Cap"]}, "", Vector3(.75, 1.75, 1.1), Vector3(0, 1.62, 0), 22], ["h_hat", {"wear": ["Shoes", "Hat"], "tone": 0}, "", Vector3(.75, 1.75, 1.1), Vector3(0, 1.62, 0), 22], ["h_top", {"hair": "top", "face": "broad"}, "", Vector3(.75, 1.75, 1.1), Vector3(0, 1.62, 0), 22]],
		"low": [["l_pads", FULL, "", Vector3(1.0, .7, 2.0), Vector3(0, .36, 0), 28], ["l_padsback", FULL, "", Vector3(1.4, .7, -1.7), Vector3(0, .36, 0), 28], ["l_shoe", {}, "", Vector3(1.0, .35, .75), Vector3(.12, .06, .05), 20], ["l_gloves", FULL, "stance", Vector3(-1.0, 1.2, 1.2), null, 18], ["l_gloves2", FULL, "stance", Vector3(0.7, 1.3, 1.3), null, 18], ["l_hand", FULL, "", Vector3(1.2, 1.1, 1.0), Vector3(.5, .95, .1), 18]]}
	for j in sets[want]:
		var k: Dictionary = HERON.duplicate() if not (want in ["team", "duo"]) else {}; k.merge(j[1], true); var body := Cricketer.build(k, "far" if a.size() > 2 else "near"); w.add_child(body); var sk: Skeleton3D = body.find_children("*", "Skeleton3D", true, false)[0]; var at := Vector3(0, .95, 0); var hands := at
		if j[2] != "":
			var p := Poser.new(sk); p.uses_bat = true
			for s in Poser.SIDES: p.hold_handle(s)
			var at_t: PackedStringArray = (j[2] + "@0").split("@"); var kind := at_t[0]; var bz := {"drive": Vector3(.72, .32, .42), "loft": Vector3(.66, .36, .36), "pull": Vector3(.45, 1.15, .5), "cut": Vector3(.12, .85, .98), "flick": Vector3(.5, .45, .1)}
			p.solve(Poser.sample(Moves.stance if kind == "stance" else Moves.stance_tap if kind == "tap" else Moves.shot(kind, bz[kind], 0.2, {"drive": 15.0, "loft": -5.0, "pull": -80.0, "cut": 80.0, "flick": -50.0}[kind], kind == "loft"), float(at_t[1]))); p.apply(); hands = p.bat_xf.origin
			var bat: Node3D = load("res://models/bat.glb").instantiate(); body.add_child(bat); bat.transform = p.bat_xf
			for m: MeshInstance3D in bat.find_children("*", "MeshInstance3D", true, false):
				var wm := StandardMaterial3D.new(); wm.albedo_texture = load("res://art/willow.png"); m.set_surface_override_material(0, wm); wm.uv1_scale.x = -1.0 if k.get("left", false) else 1.0; m.set_surface_override_material(1, Player.plain("g", Color("f6c945")))
		if j.size() > 4: at = j[4] if j[4] != null else hands
		cam.fov = j[5] if j.size() > 5 else 27; cam.look_at_from_position(j[3] if j.size() <= 4 or j[4] != null else hands + j[3], at)
		for f in 4: await process_frame
		root.get_texture().get_image().save_jpg("%s/%s.jpg" % [out, j[0]], 0.94); body.free()
	quit()
