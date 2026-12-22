extends RefCounted
## The plain body the painted crowd is made from.
static var _mats := {}
static func tex(p: String) -> Texture2D: return Player.tex(p)
static func plain(n: String, c: Color, r := 0.7) -> StandardMaterial3D: return Player.plain(n, c, r)
static func cloth(kit: String) -> StandardMaterial3D:
	if not _mats.has(kit):
		var m := StandardMaterial3D.new()
		if kit == "umpire": m.albedo_color = Color(0.055, 0.058, 0.066)
		else: m.albedo_texture = tex("kit_%s.png" % kit)
		m.roughness = 0.9; m.metallic_specular = 0.25
		m.cull_mode = BaseMaterial3D.CULL_DISABLED
		m.normal_enabled = true; m.normal_texture = tex("cloth_n.png"); m.normal_scale = 0.32
		m.uv1_triplanar = false
		_mats[kit] = m
	return _mats[kit]

static func make(tone: int) -> Player:
	var r := Player.Role.BOWLER; var kit := "umpire"; var _scene: PackedScene = load("res://models/player.glb")
	var p := Player.new(); p.role = r
	var body: Node3D = _scene.instantiate(); p.add_child(body)
	p.sk = body.find_children("*", "Skeleton3D", true, false)[0]
	p.clips = body.find_children("*", "AnimationPlayer", true, false)[0]
	for a in p.clips.get_animation_list(): p.clips.get_animation(a).loop_mode = Animation.LOOP_LINEAR
	var show := ["Skin", "Eyes", "Shirt", "Trousers", "Shoes"]
	match r:
		Player.Role.BATTER: show += ["Helmet", "Pad_l", "Pad_r", "PadTop_l", "PadTop_r", "BatGloves", "Hair"]
		Player.Role.KEEPER: show += ["Cap", "KeeperGloves", "Hair", "Pad_l", "Pad_r"]
		Player.Role.BOWLER: show += ["Hair"]
		Player.Role.UMPIRE: show += ["Hat", "Hair"]
		_: show += (["Cap", "Hair"] if tone != 1 else ["Hair"])
	var c: Array = Player.TEAM[kit]["gear"] if Player.TEAM.has(kit) else [Color("f2efe2"), Color("20242c")]; var main_c: Color = c[0]; var trim_c: Color = c[1]
	for m: MeshInstance3D in body.find_children("*", "MeshInstance3D", true, false):
		if not (m.name in show): m.free(); continue
		if m.name == "Eyes": m.visibility_range_end = 22.0
		if m.name in ["Eyes", "Hair", "BatGloves", "KeeperGloves"]: m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
		for i in m.mesh.get_surface_count():
			var n := m.mesh.surface_get_material(i).resource_name
			var mat: Material = null
			match n:
				"Skin":
					var key := "skin%d" % (tone % 3)
					if not _mats.has(key):
						var s := StandardMaterial3D.new(); s.albedo_texture = tex(key + ".png"); s.roughness = 0.62; s.metallic_specular = 0.35
						s.rim_enabled = true; s.rim = 0.25; s.rim_tint = 0.8
						_mats[key] = s
					mat = _mats[key]
				"Shirt": mat = cloth(kit)
				"Trousers": mat = cloth(kit) if kit != "umpire" else plain("ump_legs", Color("15171c"), 0.9)
				"KitMain": mat = plain(kit + "_main", main_c, 0.45)
				"KitTrim": mat = plain(kit + "_trim", trim_c, 0.6)
				"PadFace": mat = plain(kit + "_pad", (Player.TEAM[kit]["pad"] if Player.TEAM.has(kit) else Color.WHITE), 0.62)
				"PadTrim": mat = plain(kit + "_strap", main_c.darkened(0.2), 0.8)
				"ShoeTrim": mat = plain(kit + "_shoe", main_c, 0.6)
			if mat == null: mat = m.mesh.surface_get_material(i)
			(mat as StandardMaterial3D).vertex_color_use_as_albedo = true      # the model carries its own soft corner shade
			m.set_surface_override_material(i, mat)
	p.poser = Poser.new(p.sk)
	if r == Player.Role.BATTER:
		p.poser.uses_bat = true
		p.bat = load("res://models/bat.glb").instantiate(); p.sk.add_child(p.bat)
		for m: MeshInstance3D in p.bat.find_children("*", "MeshInstance3D", true, false):
			var w := StandardMaterial3D.new(); w.albedo_texture = tex("willow.png"); w.roughness = 0.5
			m.set_surface_override_material(0, w)
			m.set_surface_override_material(1, plain(kit + "_grip", trim_c, 0.8))
		for s in Poser.SIDES: p.poser.curl(s, 1.0)
	elif r == Player.Role.BOWLER:
		p.poser.curl("r", 0.16); p.poser.curl("l", 0.24)
	else:
		for s in Poser.SIDES: p.poser.curl(s, 0.35)
	p.roams = r == Player.Role.FIELDER or r == Player.Role.KEEPER
	return p

