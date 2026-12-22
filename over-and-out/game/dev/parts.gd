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
		var l := DirectionalLight3D.new(); l.rotation_degrees = a[0]; l.light_energy = a[1]; l.light_color = a[2]; l.shadow_enabled = a[3]; l.directional_shadow_max_distance = 12; l.shadow_opacity = 0.8; w.add_child(l)
	var f := MeshInstance3D.new(); var pm := PlaneMesh.new(); pm.size = Vector2(30, 30); f.mesh = pm; var fm := StandardMaterial3D.new(); fm.albedo_color = Color("3c424b"); fm.roughness = 1; f.material_override = fm; w.add_child(f)
func _initialize():
	var a := OS.get_cmdline_user_args(); var out: String = a[0]; var want: String = a[1]; Moves.setup(); w = Node3D.new(); root.add_child(w); _light(); cam = Camera3D.new(); w.add_child(cam); cam.current = true
	root.msaa_3d = Viewport.MSAA_4X; await process_frame
	var F := Vector3(0, .95, 4.4); var sets := {
		"body": [["b_front", {}, "", F], ["b_side", {}, "", Vector3(4.4, .95, 0)], ["b_back", {}, "", Vector3(0, .95, -4.4)], ["b_ready", {}, "stance", Vector3(-3.2, 1.0, 3.0)], ["b_readyback", {}, "stance", Vector3(3.2, 1.2, -3.2)], ["b_head", {}, "", Vector3(.35, 1.72, 1.1), Vector3(0, 1.66, 0), 22]],
		"kit": [["k_front", FULL, "", F], ["k_side", FULL, "", Vector3(4.4, .95, 0)], ["k_back", FULL, "", Vector3(0, .95, -4.4)], ["k_ready", FULL, "stance", Vector3(-3.2, 1.0, 3.0)], ["k_readyback", FULL, "stance", Vector3(3.2, 1.2, -3.2)], ["k_head", FULL, "", Vector3(.75, 1.75, 1.0), Vector3(0, 1.62, 0), 24]],
		"items": [["i_1", {"only": ["Helmet"]}, "", Vector3(.8, 1.85, 1.1), Vector3(0, 1.66, 0), 19], ["i_2", {"only": ["Pads"]}, "", Vector3(1.0, .8, 2.2), Vector3(0, .38, 0), 22], ["i_3", {"only": ["BatGloves"]}, "", Vector3(1.5, 1.5, 1.3), Vector3(.49, 1.04, .23), 13], ["i_4", {"only": ["Shoes"]}, "", Vector3(1.0, .5, 1.2), Vector3(0.02, .05, .05), 20], ["i_5", {"only": ["Cap"]}, "", Vector3(.8, 1.85, 1.1), Vector3(0, 1.72, 0), 17], ["i_6", {"only": []}, "stance", Vector3(-1.2, .3, 1.5), Vector3(.10, .98, .62), 34]],
		"heads": [["h_front", FULL, "", Vector3(0, 1.72, 1.4), Vector3(0, 1.62, 0), 22], ["h_side", FULL, "", Vector3(1.4, 1.72, 0.1), Vector3(0, 1.62, 0), 22], ["h_back", FULL, "", Vector3(0.5, 1.85, -1.3), Vector3(0, 1.62, 0), 22], ["h_cap", {"wear": ["Shoes", "Cap"]}, "", Vector3(.75, 1.75, 1.1), Vector3(0, 1.62, 0), 22], ["h_hat", {"wear": ["Shoes", "Hat"], "tone": 0}, "", Vector3(.75, 1.75, 1.1), Vector3(0, 1.62, 0), 22], ["h_top", {"hair": "top", "face": "broad"}, "", Vector3(.75, 1.75, 1.1), Vector3(0, 1.62, 0), 22]],
		"low": [["l_pads", FULL, "", Vector3(1.0, .7, 2.0), Vector3(0, .36, 0), 28], ["l_padsback", FULL, "", Vector3(1.4, .7, -1.7), Vector3(0, .36, 0), 28], ["l_shoe", {}, "", Vector3(1.0, .35, .75), Vector3(.12, .06, .05), 20], ["l_gloves", FULL, "stance", Vector3(-1.0, 1.2, 1.2), null, 18], ["l_gloves2", FULL, "stance", Vector3(0.7, 1.3, 1.3), null, 18], ["l_hand", FULL, "", Vector3(1.2, 1.1, 1.0), Vector3(.5, .95, .1), 18]]}
	for j in sets[want]:
		var k: Dictionary = HERON.duplicate(); k.merge(j[1], true); var body := Cricketer.build(k); w.add_child(body); var sk: Skeleton3D = body.find_children("*", "Skeleton3D", true, false)[0]; var at := Vector3(0, .95, 0); var hands := at
		if j[2] != "":
			var p := Poser.new(sk); p.uses_bat = true
			for s in Poser.SIDES: p.curl(s, 1.0)
			p.solve(Poser.sample((Moves.stance if j[2] == "stance" else Moves.shot(j[2], Vector3(.72,.32,.42), 0.2, 15.0, false)), 0.0)); p.apply(); hands = p.bat_xf.origin
			var bat: Node3D = load("res://models/bat.glb").instantiate(); body.add_child(bat); bat.transform = p.bat_xf
			for m: MeshInstance3D in bat.find_children("*", "MeshInstance3D", true, false):
				var wm := StandardMaterial3D.new(); wm.albedo_texture = load("res://art/willow.png"); m.set_surface_override_material(0, wm); m.set_surface_override_material(1, Player.plain("g", Color("f6c945")))
		if j.size() > 4: at = j[4] if j[4] != null else hands
		cam.fov = j[5] if j.size() > 5 else 27; cam.look_at_from_position(j[3] if j.size() <= 4 or j[4] != null else hands + j[3], at)
		for f in 4: await process_frame
		root.get_texture().get_image().save_jpg("%s/%s.jpg" % [out, j[0]], 0.94); body.free()
	quit()
