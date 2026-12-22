class_name Player
extends Node3D
## One cricketer: model, kit, gear and movement.

enum Role { BATTER, BOWLER, KEEPER, FIELDER, UMPIRE }
static var _scene: PackedScene
static var _mats := {}

var role: Role
var poser: Poser
var clips: AnimationPlayer
var bat: Node3D
var sk: Skeleton3D
var keyset: Array = []
var key_t := 0.0
var key_rate := 1.0
var _from := {}
var _mix := 1.0
var _mix_time := 0.2
var home := Vector3.ZERO
var goal := Vector3.ZERO
var speed := 0.0
var top_speed := 6.6
var face_at := Vector3.ZERO
var clip := ""
var roams := false            # walks and runs to goal by itself
var shuffle := 0.0            # small steps in the crease
var legs := 0                 # runs still to complete
var wait := 0.0
var _bat_hold := Transform3D()
var _step := 0.0

static func tex(path: String) -> Texture2D: return load("res://art/" + path)

static func cloth(kit: String) -> StandardMaterial3D:
	if not _mats.has(kit):
		var m := StandardMaterial3D.new()
		if kit == "umpire": m.albedo_color = Color(0.93, 0.93, 0.90)
		else: m.albedo_texture = tex("kit_%s.png" % kit)
		m.roughness = 0.9; m.metallic_specular = 0.25
		m.cull_mode = BaseMaterial3D.CULL_DISABLED
		m.normal_enabled = true; m.normal_texture = tex("cloth_n.png"); m.normal_scale = 0.32
		m.uv1_triplanar = false
		_mats[kit] = m
	return _mats[kit]

static func plain(name: String, c: Color, rough := 0.7, metal := 0.0) -> StandardMaterial3D:
	if not _mats.has(name):
		var m := StandardMaterial3D.new(); m.albedo_color = c; m.roughness = rough; m.metallic = metal
		m.cull_mode = BaseMaterial3D.CULL_DISABLED
		_mats[name] = m
	return _mats[name]

## The teams are made up. colours: shirt, trim, bat grip; edge: small strengths used by the computer and the bowling.
const TEAM := {
	"herons": {"name": "HERONS", "town": "Saltmarsh", "c": [Color("1660b8"), Color("ffd23c")], "gear": [Color("145c96"), Color("ffd240")], "bat": 0.02, "bowl": 0.0, "line": "Steady hands, strong off the front foot"},
	"kites": {"name": "KITES", "town": "Redcliff", "c": [Color("b01e2c"), Color("ffe9c8")], "gear": [Color("8e1a20"), Color("ffe8c4")], "bat": 0.0, "bowl": 0.02, "line": "Quick bowlers who hit the deck hard"},
	"otters": {"name": "OTTERS", "town": "Greenwater", "c": [Color("0f7a4c"), Color("f4f7ee")], "gear": [Color("0f6846"), Color("f0f4e2")], "bat": 0.01, "bowl": 0.01, "line": "Sharp in the field, hard to shift"},
	"embers": {"name": "EMBERS", "town": "Ashfield", "c": [Color("33343d"), Color("ff8a2a")], "gear": [Color("2b2c35"), Color("f07a20")], "bat": 0.03, "bowl": -0.01, "line": "Swing at everything, ask questions later"},
}
static func make(r: Role, kit: String, tone: int) -> Player:
	if _scene == null: _scene = load("res://models/player.glb")
	var p := Player.new(); p.role = r
	var body: Node3D = _scene.instantiate(); p.add_child(body)
	p.sk = body.find_children("*", "Skeleton3D", true, false)[0]
	p.clips = body.find_children("*", "AnimationPlayer", true, false)[0]
	for a in p.clips.get_animation_list(): p.clips.get_animation(a).loop_mode = Animation.LOOP_LINEAR
	var show := ["Skin", "Eyes", "Shirt", "Trousers", "Shoes"]
	match r:
		Role.BATTER: show += ["Helmet", "Pad_l", "Pad_r", "PadTop_l", "PadTop_r", "BatGloves", "Hair"]
		Role.KEEPER: show += ["Cap", "KeeperGloves", "Hair", "Pad_l", "Pad_r"]
		Role.BOWLER: show += ["Hair"]
		Role.UMPIRE: show += ["Cap", "Hair"]
		_: show += (["Cap", "Hair"] if tone != 1 else ["Hair"])
	var c: Array = TEAM[kit]["gear"] if TEAM.has(kit) else [Color("f2efe2"), Color("20242c")]; var main_c: Color = c[0]; var trim_c: Color = c[1]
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
				"Trousers": mat = cloth(kit) if kit != "umpire" else plain("ump_legs", Color("1d222b"), 0.9)
				"KitMain": mat = plain(kit + "_main", main_c, 0.45)
				"KitTrim": mat = plain(kit + "_trim", trim_c, 0.6)
				"PadTrim": mat = plain(kit + "_strap", main_c.darkened(0.2), 0.8)
				"ShoeTrim": mat = plain(kit + "_shoe", main_c, 0.6)
			if mat == null: mat = m.mesh.surface_get_material(i)
			(mat as StandardMaterial3D).vertex_color_use_as_albedo = true      # the model carries its own soft corner shade
			m.set_surface_override_material(i, mat)
	p.poser = Poser.new(p.sk)
	if r == Role.BATTER:
		p.poser.uses_bat = true
		p.bat = load("res://models/bat.glb").instantiate(); p.sk.add_child(p.bat)
		for m: MeshInstance3D in p.bat.find_children("*", "MeshInstance3D", true, false):
			var w := StandardMaterial3D.new(); w.albedo_texture = tex("willow.png"); w.roughness = 0.5
			m.set_surface_override_material(0, w)
			m.set_surface_override_material(1, plain(kit + "_grip", trim_c, 0.8))
		for s in Poser.SIDES: p.poser.curl(s, 1.0)
	elif r == Role.BOWLER:
		p.poser.curl("r", 0.16); p.poser.curl("l", 0.24)
	else:
		for s in Poser.SIDES: p.poser.curl(s, 0.35)
	p.roams = r == Role.FIELDER or r == Role.KEEPER
	return p

## Starts a hand-made movement; at is where in it to begin.
func perform(ks: Array, at := 0.0, rate := 1.0, blend := 0.2) -> void:
	_from = poser.snapshot(); _mix = 0.0 if blend > 0.0 else 1.0; _mix_time = maxf(blend, 0.001)
	clips.stop(true); clip = ""
	keyset = ks; key_t = at; key_rate = rate

func run_clip(name: String, rate := 1.0, blend := 0.2) -> void:
	keyset = []
	if clip != name:
		clips.play(name, blend); clip = name
	clips.speed_scale = rate

func go_to(p: Vector3, v := 6.6) -> void: goal = p; top_speed = v

func _process(dt: float) -> void:
	if roams:
		if role == Role.BATTER: _between_wickets(dt)
		else: _move(dt)
	if keyset.size() > 0:
		key_t += dt * key_rate
		_mix = minf(1.0, _mix + dt / _mix_time)
		var v := Poser.sample(keyset, key_t)
		if shuffle > 0.01:                                   # lift the feet in turn while moving in the crease
			v = v.duplicate(); _step += dt * 15.0
			Poser.add(v, "lf", 1, maxf(0.0, sin(_step)) * 0.07 * shuffle); Poser.add(v, "rf", 1, maxf(0.0, -sin(_step)) * 0.07 * shuffle)
		poser.solve(v)
		poser.apply(smoothstep(0.0, 1.0, _mix), _from)
		if bat:
			bat.transform = poser.bat_xf
			_bat_hold = Transform3D(poser.turn["hand_r"] * poser.rest["hand_r"].basis, poser.at["hand_r"]).affine_inverse() * poser.bat_xf
	elif bat: bat.transform = sk.get_bone_global_pose(poser.id["hand_r"]) * _bat_hold

func _between_wickets(dt: float) -> void:
	wait -= dt
	if wait > 0.0 or legs <= 0: return
	var to := goal - position; to.y = 0.0
	if to.length() < 0.35:
		legs -= 1
		if legs > 0: goal = Vector3(goal.x, 0, -goal.z); speed = 1.5
		else: speed = 0.0; run_clip("Idle", 1.0, 0.25)
		return
	speed = move_toward(speed, top_speed, dt * 12.0)
	position += to.normalized() * minf(speed * dt, to.length()); _turn(to, dt * 14.0)
	run_clip("Sprint", speed / 6.2, 0.15)

func _move(dt: float) -> void:
	var to := goal - position; to.y = 0.0
	var d := to.length()
	if d > 0.15:
		speed = move_toward(speed, minf(top_speed, 1.2 + d * 4.0), dt * 14.0)
		position += to / d * minf(speed * dt, d)
		_turn(to, dt * 10.0)
		if speed > 4.6: run_clip("Sprint", speed / 6.2)
		elif speed > 1.9: run_clip("Jog", speed / 3.6)
		else: run_clip("Walk", maxf(speed, 0.8) / 1.3)
	else:
		speed = 0.0
		if clip == "Sprint" or clip == "Jog" or clip == "Walk": settle()
		_turn(face_at - position, dt * 6.0)

func settle() -> void:
	perform(Moves.keeper_ready if role == Role.KEEPER else Moves.fielder_ready, 0.0, 1.0, 0.3)

func _turn(to: Vector3, k: float) -> void:
	to.y = 0.0
	if to.length() > 0.05: rotation.y = lerp_angle(rotation.y, atan2(to.x, to.z), clampf(k, 0.0, 1.0))
