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

static func plain(name: String, c: Color, rough := 0.7, metal := 0.0) -> StandardMaterial3D:
	if not _mats.has(name):
		var m := StandardMaterial3D.new(); m.albedo_color = c; m.roughness = rough; m.metallic = metal
		m.cull_mode = BaseMaterial3D.CULL_DISABLED
		_mats[name] = m
	return _mats[name]

## The teams are made up. colours: shirt, trim, bat grip; edge: small strengths used by the computer and the bowling.
const TEAM := {
	"herons": {"name": "HERONS", "town": "Saltmarsh", "c": [Color("1660b8"), Color("ffd23c")], "bat": 0.02, "bowl": 0.0, "line": "Steady hands, strong off the front foot"},
	"kites": {"name": "KITES", "town": "Redcliff", "c": [Color("b01e2c"), Color("ffe9c8")], "bat": 0.0, "bowl": 0.02, "line": "Quick bowlers who hit the deck hard"},
	"otters": {"name": "OTTERS", "town": "Greenwater", "c": [Color("0f7a4c"), Color("f4f7ee")], "bat": 0.01, "bowl": 0.01, "line": "Sharp in the field, hard to shift"},
	"embers": {"name": "EMBERS", "town": "Ashfield", "c": [Color("33343d"), Color("ff8a2a")], "bat": 0.03, "bowl": -0.01, "line": "Swing at everything, ask questions later"},
}
const TONES := [Vector3(1, 1, 1), Vector3(0.52, 0.42, 0.36), Vector3(0.76, 0.66, 0.58), Vector3(0.90, 0.84, 0.78)]
const DARK := {"Bowler": [Vector3(2.0, 1.95, 1.9), Vector3(1.7, 1.6, 1.55), Vector3(3.0, 3.1, 3.2), Vector3(2.3, 2.3, 2.3)]}      # this model starts out dark
const REF := {"Batter": 0.030, "Bowler": 0.0102, "Fielder": 0.0091, "Keeper": 0.0148, "Umpire": 1.0}

static func dress(model: String, kit: String, tone: int) -> ShaderMaterial:
	var key := "%s/%s/%d" % [model, kit, tone]
	if not _mats.has(key):
		var m := ShaderMaterial.new(); m.shader = load("res://art/squad.gdshader"); var f := "sq_" + model.to_lower()
		m.set_shader_parameter("skin_tex", tex(f + ".png")); m.set_shader_parameter("mask_tex", tex(f + "_mask.png"))
		if ResourceLoader.exists("res://art/" + f + "_n.png"): m.set_shader_parameter("bump_tex", tex(f + "_n.png"))
		else: m.set_shader_parameter("bump", 0.0)
		if TEAM.has(kit):
			m.set_shader_parameter("main_c", TEAM[kit]["c"][0]); m.set_shader_parameter("trim_c", TEAM[kit]["c"][1])
		m.set_shader_parameter("ref", REF[model]); m.set_shader_parameter("tone", DARK.get(model, TONES)[tone % 4])
		_mats[key] = m
	return _mats[key]

static func make(r: Role, kit: String, tone: int) -> Player:
	if _scene == null: _scene = load("res://models/squad.glb")
	var p := Player.new(); p.role = r
	var body: Node3D = _scene.instantiate(); p.add_child(body)
	p.sk = body.find_children("*", "Skeleton3D", true, false)[0]
	p.clips = body.find_children("*", "AnimationPlayer", true, false)[0]
	for a in p.clips.get_animation_list(): p.clips.get_animation(a).loop_mode = Animation.LOOP_LINEAR
	var model: String = {Role.BATTER: "Batter", Role.KEEPER: "Keeper", Role.BOWLER: "Bowler" if tone % 2 == 1 else "Fielder", Role.UMPIRE: "Umpire"}.get(r, "Fielder" if tone != 1 else "Bowler")
	var c: Array = TEAM[kit]["c"] if TEAM.has(kit) else [Color.WHITE, Color.WHITE]
	for m: MeshInstance3D in body.find_children("*", "MeshInstance3D", true, false):
		if m.name != model and not (r == Role.BATTER and m.name == "BatGloves"): m.free(); continue
		if m.name == model: m.set_surface_override_material(0, dress(model, kit, tone)); continue
		m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
		for i in m.mesh.get_surface_count():
			match m.mesh.surface_get_material(i).resource_name:
				"KitMain": m.set_surface_override_material(i, plain(kit + "_main", c[0], 0.6))
				"KitTrim": m.set_surface_override_material(i, plain(kit + "_trim", c[1], 0.7))
	p.poser = Poser.new(p.sk)
	if r == Role.BATTER:
		p.poser.uses_bat = true
		p.bat = load("res://models/bat.glb").instantiate(); p.sk.add_child(p.bat)
		for m: MeshInstance3D in p.bat.find_children("*", "MeshInstance3D", true, false):
			var w := StandardMaterial3D.new(); w.albedo_texture = tex("willow.png"); w.roughness = 0.5
			m.set_surface_override_material(0, w)
			m.set_surface_override_material(1, plain(kit + "_grip", c[1], 0.8))
		for s in Poser.SIDES: p.poser.curl(s, 1.0)
	elif r == Role.BOWLER:
		p.poser.curl("r", 0.45); p.poser.curl("l", 0.35)
	elif r != Role.KEEPER:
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
