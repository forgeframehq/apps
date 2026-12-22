class_name Player
extends Node3D
## One cricketer: model, kit, gear and movement.

enum Role { BATTER, BOWLER, KEEPER, FIELDER, UMPIRE }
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
var taps := false             # this batter's stance: taps the bat by the back foot, or holds it up
var _now := PackedFloat32Array()
var _start := PackedFloat32Array()      # the last pose as numbers, to blend from with both hands still on the bat

static func tex(path: String) -> Texture2D: return load("res://art/" + path)

static func plain(name: String, c: Color, rough := 0.7, metal := 0.0) -> StandardMaterial3D:
	if not _mats.has(name):
		var m := StandardMaterial3D.new(); m.albedo_color = c; m.roughness = rough; m.metallic = metal
		m.cull_mode = BaseMaterial3D.CULL_DISABLED
		_mats[name] = m
	return _mats[name]

## The teams and everyone in them are made up. c: shirt, trim; gear: helmet and cap, their trim; bat, bowl: small strengths used by the computer and the bowling.
const TEAM := {
	"herons": {"name": "HERONS", "town": "Saltmarsh", "c": [Color("1453a6"), Color("ffd23c")], "side": Color("0f3f86"), "gear": [Color("16305c"), Color("f6c945")], "pad": Color("1d3870"), "bat": 0.02, "bowl": 0.0, "line": "Steady hands, strong off the front foot"},
	"kites": {"name": "KITES", "town": "Redcliff", "c": [Color("861422"), Color("ffe9c8")], "side": Color("540b18"), "gear": [Color("4d1020"), Color("f2d6a4")], "pad": Color("f0ece2"), "bat": 0.0, "bowl": 0.02, "line": "Quick bowlers who hit the deck hard"},
	"otters": {"name": "OTTERS", "town": "Greenwater", "c": [Color("0f7a4c"), Color("f4f7ee")], "side": Color("0a4a30"), "gear": [Color("0c4a34"), Color("f0f4e2")], "pad": Color("e8e8e0"), "bat": 0.01, "bowl": 0.01, "line": "Sharp in the field, hard to shift"},
	"embers": {"name": "EMBERS", "town": "Ashfield", "c": [Color("33343d"), Color("ff8a2a")], "side": Color("ff8a2a"), "gear": [Color("23242c"), Color("f07a20")], "pad": Color("2a2b34"), "bat": 0.03, "bowl": -0.01, "line": "Swing at everything, ask questions later"},
}
## Eleven names a side, batters first. The number on the back follows from the place in the list.
const SQUAD := {
	"herons": ["ADEBO", "QUILLON", "MARROW", "TAVISH", "OKELO", "FENNICK", "BRISCO", "DUNMERE", "SARKO", "WREN", "PELLO"],
	"kites": ["TALLIS", "ORRIN", "VANE", "CASTELL", "NAKOA", "RUSKIN", "IMBERT", "STRAND", "JURADO", "KEELING", "OSEI"],
	"otters": ["LINDQVIST", "BARROW", "MOTTE", "CALLOW", "ZUBERI", "HARKER", "SOLANO", "TWEED", "ANSAH", "PIKE", "RILEN"],
	"embers": ["MARLOWE", "KESTON", "DRAY", "ABARA", "FALLOW", "GRIMSBY", "NOVAK", "LOMU", "PARRISH", "TENNEY", "YARROW"]}
const NUMBERS := {"herons": [63, 24, 81, 9, 47, 56, 12, 38, 90, 71, 29], "kites": [52, 16, 77, 31, 85, 4, 60, 43, 98, 22, 69], "otters": [71, 35, 8, 92, 54, 26, 61, 13, 87, 40, 79], "embers": [84, 19, 65, 37, 2, 73, 58, 91, 28, 46, 14]}
## Eleven builds and faces, shared out differently in each team: skin tone, face, build (+ heavy, - lean), height, hair, beard, hair colour, and whether they tap the bat while they wait (or hold it up).
const FOLK := [[3, "", 0.10, 1.0, "crop", 0.5, "15100d", true], [1, "long", -0.25, 1.0, "top", 0.15, "3a2414", false], [4, "broad", 0.55, 1.03, "crop", 0.7, "0e0b0a", true], [2, "round", 0.0, 0.96, "top", 0.05, "14100e", false], [0, "long", 0.30, 1.04, "crop", 0.6, "6a3c1c", true],
	[5, "broad", -0.45, 1.02, "crop", 0.2, "0c0a09", false], [2, "", 0.70, 0.98, "crop", 0.9, "1a120e", true], [1, "round", -0.60, 0.97, "crop", 0.0, "2a1a10", false], [3, "long", 0.25, 1.05, "top", 0.35, "120e0c", true], [0, "", 0.0, 0.99, "top", 0.25, "8a5a2c", false], [4, "", -0.20, 1.0, "top", 0.4, "0e0b0a", true]]

## This player's settings: who (0 to 10) picks the person, kit the colours.
static func look(r: Role, kit: String, who: int) -> Dictionary:
	if r == Role.UMPIRE:
		return {"wear": ["Shoes", "Hat"], "tone": 1, "face": "long", "heavy": 0.35, "beard": 0.15, "hair_colour": Color("77726c"), "shirt": Color("24262c"), "side": Color("181a1f"), "trim": Color("9aa0a8"), "trousers": Color("1b1d22"), "stripe": 0.0, "cap": Color("e9e4d6"), "gear_trim": Color("24262c"), "shoe_mark": Color("24262c")}
	who = posmod(who, 11); var t: Dictionary = TEAM[kit]; var f: Array = FOLK[(who + TEAM.keys().find(kit) * 4) % 11] if r != Role.BATTER or who > 0 else FOLK[[0, 1, 9, 2][TEAM.keys().find(kit)]]
	var gear: Array = {Role.BATTER: ["Helmet", "Pads", "BatGloves"], Role.KEEPER: ["Cap", "Pads", "KeeperGloves"], Role.BOWLER: [], Role.FIELDER: ["Cap"] if who % 3 != 1 else []}[r]
	return {"wear": ["Shoes"] + gear, "tone": f[0], "face": f[1], "heavy": maxf(0.0, f[2]), "lean": maxf(0.0, -f[2]), "height": f[3] if r != Role.BATTER and r != Role.BOWLER else 1.0, "hair": f[4], "beard": f[5], "hair_colour": Color(f[6] as String),
		"name": SQUAD[kit][who], "number": NUMBERS[kit][who], "word": t["name"], "shirt": t["c"][0], "side": t["side"], "trim": t["c"][1], "trousers": t["c"][0], "ink": Color("f6f7f4") if t["c"][0].get_luminance() < 0.5 else Color("16181c"),
		"gear": t["gear"][0], "gear_trim": t["gear"][1], "pads": t["pad"], "cap": t["gear"][0], "shoe_mark": t["c"][0]}

static func make(r: Role, kit: String, who: int, near := false) -> Player:
	var p := Player.new(); p.role = r
	var body := Cricketer.build(look(r, kit, who), "near" if near else "far"); p.add_child(body)
	p.sk = body.find_children("*", "Skeleton3D", true, false)[0]
	p.clips = body.find_children("*", "AnimationPlayer", true, false)[0]
	for a in p.clips.get_animation_list(): p.clips.get_animation(a).loop_mode = Animation.LOOP_LINEAR
	for m: MeshInstance3D in body.find_children("*", "MeshInstance3D", true, false):
		if r == Role.FIELDER or r == Role.KEEPER or r == Role.UMPIRE:      # far away: simpler shapes sooner, and only the big ones throw a shadow
			m.lod_bias = 0.6
			if not (m.name in ["Shirt", "Trousers", "Body"]): m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	p.poser = Poser.new(p.sk)
	if r == Role.BATTER:
		p.poser.uses_bat = true; p.process_priority = 1      # after the clips, so that the bat hand has the last word
		p.bat = load("res://models/bat.glb").instantiate(); body.add_child(p.bat)
		for m: MeshInstance3D in p.bat.find_children("*", "MeshInstance3D", true, false):
			var w := StandardMaterial3D.new(); w.albedo_texture = tex("willow.png"); w.roughness = 0.5
			m.set_surface_override_material(0, w); m.set_surface_override_material(1, plain(kit + "_grip", TEAM[kit]["gear"][1], 0.8))
	for s in Poser.SIDES:
		if r == Role.BATTER: p.poser.hold_handle(s)
		else: p.poser.curl(s, 0.3 if r != Role.KEEPER else 0.12)
	p.taps = r == Role.BATTER and FOLK[posmod(who, 11)][7]
	p.roams = r == Role.FIELDER or r == Role.KEEPER
	return p

func wait_for_ball(blend := 0.0) -> void: perform(Moves.stance_tap if taps else Moves.stance, 0.0, 1.0, blend)
func lift_bat() -> void: perform(Moves.backlift_tap if taps else Moves.backlift, 0.0, 1.0, 0.12)

## Starts a hand-made movement; at is where in it to begin.
func perform(ks: Array, at := 0.0, rate := 1.0, blend := 0.2) -> void:
	if clip != "" or not poser.uses_bat: _start = PackedFloat32Array()
	else: _start = _now
	_from = poser.snapshot(); _mix = 0.0 if blend > 0.0 else 1.0; _mix_time = maxf(blend, 0.001)
	if clip != "" and role == Role.BATTER: poser.hold_handle("l")
	clips.stop(true); clip = ""
	keyset = ks; key_t = at; key_rate = rate

func run_clip(name: String, rate := 1.0, blend := 0.2) -> void:
	keyset = []
	if clip == "" and role == Role.BATTER: poser.curl("l", 0.45)      # the left hand comes off the bat to run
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
		if poser.uses_bat and _start.size() > 0:
			var k := smoothstep(0.0, 1.0, _mix)
			if k < 1.0:
				v = v.duplicate()
				for i in v.size(): v[i] = lerpf(_start[i], v[i], k)
			poser.solve(v); poser.apply()
		else: poser.solve(v); poser.apply(smoothstep(0.0, 1.0, _mix), _from)
		_now = v
		if bat:
			bat.transform = poser.bat_xf
			_bat_hold = Transform3D(poser.turn["hand_r"] * poser.rest["hand_r"].basis, poser.at["hand_r"]).affine_inverse() * poser.bat_xf
	elif bat:
		if role == Role.BATTER: poser.carry_bat()
		bat.transform = sk.get_bone_global_pose(poser.id["hand_r"]) * _bat_hold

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
