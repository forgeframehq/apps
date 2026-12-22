extends Node3D
## One over of cricket, bat or ball in hand: runs each delivery from the bowler's mark to the scorebook.

enum { FRONT, READY, RUNUP, FLIGHT, HIT, DEAD, BREAK, OVER }      # FRONT is every screen before a match
const PACE := [[0.66, 0.82, 0.135], [0.80, 0.88, 0.110], [0.94, 0.97, 0.088]]      # game speed, bowling speed, timing window
const RELEASE_ROOT := Vector3(-0.62, 0, 8.95)
const GUARD := Vector3(0.36, 0, -8.80)
const TAP_AT := Moves.REL - 0.12          # when a bowler should tap, within the bowling movement

var state := FRONT
var t := 0.0                      # seconds in this state
var opts := {"pace": 1, "cam": 0, "sound": 0, "lag": 0, "you": 0, "opp": 1}      # lag: milliseconds this player tends to be late
var save := {"played": 0, "won": 0, "streak": 0, "best_streak": 0, "sixes": 0, "wickets": 0}
var mode := "bat"                 # bat, bowl, full, nets
var user_bats := true
var first := {}                   # the first innings of a full match
var target := 0                   # 0 while setting one
var runs := 0; var wickets := 0; var balls := 0; var extras := 0; var log: Array[String] = []
var ground: Ground; var hud: Hud; var sfx: Sfx
var striker: Player; var partner: Player; var bowler: Player; var umpire: Player; var fielders := {}; var cast := ""
var field_name := "Balanced"
var ball_node: MeshInstance3D; var trail: MeshInstance3D; var ring: MeshInstance3D; var stand_mark: MeshInstance3D
var cam: Camera3D
var rng := RandomNumberGenerator.new()
var plan := {}; var path := {}; var ft := 0.0                # this delivery, and time since release
var ball_kind := "FAST"; var aim := Vector2(-0.12, -3.4); var tap_err := INF; var no_ball := false      # the player's own bowling
var ai := {}; var last_kph := 0.0; var last_kind := ""
var stroke := {}; var hit_path := {}; var ht := 0.0; var fate := {}; var miss := {}
var played := false; var bounced := false; var settled := false; var in_hand: Player = null
var throw_from := Vector3.ZERO; var throw_t := -1.0; var throw_len := 0.6
var trail_pts: PackedVector3Array = []
var cut := ""; var cut_t := 0.0; var shake := 0.0; var hit_dir := Vector3.BACK
var cam_pos := Vector3.ZERO; var cam_at := Vector3.ZERO
var run_d := 0.0; var _foot := 0.0; var run_v := 0.0; var leapt := false; var lifted := false
var errs: Array[float] = []; var net_len := 0                # practice: recent timing, and which length to face
var show := {}                    # what the front screens are showing: {screen, ...}
var pilot: Node                                             # plays by itself in tests

func _ready() -> void:
	rng.randomize(); Moves.setup(); _load()
	DisplayServer.screen_set_keep_on(true)
	for a in OS.get_cmdline_user_args():
		if a.begins_with("--auto="): pilot = load("res://dev/pilot.gd").new(); pilot.m = self; rng.seed = 12
	for a in OS.get_cmdline_user_args():
		if a.begins_with("--seed="): rng.seed = int(a.trim_prefix("--seed="))
	seed(rng.seed)
	ground = Ground.new(); add_child(ground)
	sfx = Sfx.new(); add_child(sfx); sfx.set_on(opts["sound"] == 0)
	umpire = Player.make(Player.Role.UMPIRE, "umpire", 0); add_child(umpire)
	umpire.position = Vector3(0.35, 0, 12.4); umpire.rotation.y = PI; umpire.perform(Moves.umpire_still, 0, 1, 0)
	_people(you(), opp()); _ball()
	cam = Camera3D.new(); cam.far = 900.0; cam.near = 0.15; add_child(cam)
	var layer := CanvasLayer.new(); add_child(layer)
	hud = Hud.new(); hud.m = self; layer.add_child(hud)
	hud.swiped.connect(_on_swipe)
	hud.option_changed.connect(func(): sfx.set_on(opts["sound"] == 0); _save())
	_set_grade(0); front("title")
	if pilot: add_child(pilot)

func _load() -> void:
	var c := ConfigFile.new()
	if c.load("user://over.cfg") == OK:
		for k in save: save[k] = c.get_value("stats", k, save[k])
		for k in opts: opts[k] = int(c.get_value("opts2", k, opts[k]))
func _save() -> void:
	if pilot: return
	var c := ConfigFile.new()
	for k in save: c.set_value("stats", k, save[k])
	for k in opts: c.set_value("opts2", k, opts[k])
	c.save("user://over.cfg")

func you() -> String: return Player.TEAM.keys()[opts["you"] % 4]
func opp() -> String: return Player.TEAM.keys()[opts["opp"] % 4]
func bat_team() -> String: return you() if user_bats else opp()
func bowl_team() -> String: return opp() if user_bats else you()

func _people(bat: String, bowl: String) -> void:
	if cast == bat + bowl: return
	cast = bat + bowl
	for p in [striker, partner, bowler] + fielders.values():
		if p: p.free()
	fielders.clear(); in_hand = null
	striker = Player.make(Player.Role.BATTER, bat, 0); partner = Player.make(Player.Role.BATTER, bat, 1)
	bowler = Player.make(Player.Role.BOWLER, bowl, 1)
	for p in [striker, partner, bowler]: add_child(p)
	var i := 0
	for n in Rules.FIELDS[field_name]:
		var p := Player.make(Player.Role.KEEPER if n == "keeper" else Player.Role.FIELDER, bowl, [0, 2, 1, 3, 0, 1, 3, 2, 0, 3][i]); add_child(p)
		p.scale = Vector3.ONE * (0.97 + 0.012 * (i % 5)); fielders[n] = p; i += 1
	set_field(field_name, true)

## Moves the ten fielders to a setting; now puts them there at once, otherwise they run.
func set_field(name: String, now := false) -> void:
	field_name = name; var who := fielders.values(); fielders = {}; var i := 0
	for n in Rules.FIELDS[name]:
		var p: Player = who[i]; var at: Vector2 = Rules.FIELDS[name][n]; fielders[n] = p; i += 1
		p.home = Vector3(at.x, 0, at.y); p.face_at = Vector3(0, 0, -9)
		if now: _post(p)
		else: p.roams = true; p.go_to(p.home, 7.0)

func _post(p: Player) -> void:
	p.position = p.home; p.goal = p.home; p.speed = 0.0; p.roams = true; p.rotation.y = atan2(-p.home.x, -9.0 - p.home.z); p.settle(); p.key_t = randf() * 1.5

static func ball_skin() -> ShaderMaterial:
	var sh := Shader.new(); sh.code = """
shader_type spatial;
varying vec3 o;
void vertex() { o = normalize(VERTEX); }
void fragment() {
	float seam = smoothstep(0.17, 0.12, abs(o.y)); float st = step(0.5, fract(atan(o.z, o.x) * 9.0)) * step(0.03, abs(o.y));
	ALBEDO = mix(vec3(0.95, 0.94, 0.90), vec3(0.72, 0.10, 0.08), seam * st); ROUGHNESS = 0.35; EMISSION = ALBEDO * 0.22;
}"""
	var m := ShaderMaterial.new(); m.shader = sh
	return m

func _ball() -> void:
	var s := SphereMesh.new(); s.radius = Ball.R * 1.12; s.height = s.radius * 2; s.radial_segments = 20; s.rings = 10
	ball_node = MeshInstance3D.new(); ball_node.mesh = s; ball_node.material_override = ball_skin(); add_child(ball_node)
	trail = MeshInstance3D.new(); trail.mesh = ImmediateMesh.new(); trail.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(trail)
	var tm := StandardMaterial3D.new(); tm.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; tm.vertex_color_use_as_albedo = true; tm.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA; tm.cull_mode = BaseMaterial3D.CULL_DISABLED; trail.material_override = tm
	var rm := TorusMesh.new(); rm.inner_radius = 0.15; rm.outer_radius = 0.225; rm.rings = 28; rm.ring_segments = 5
	ring = MeshInstance3D.new(); ring.mesh = rm; ring.scale.y = 0.3; ring.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(ring)
	var gm := StandardMaterial3D.new(); gm.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; gm.albedo_color = Color("ffc428"); ring.material_override = gm; ring.visible = false
	var bm := BoxMesh.new(); bm.size = Vector3(0.10, 0.02, 0.62)
	stand_mark = MeshInstance3D.new(); stand_mark.mesh = bm; stand_mark.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; stand_mark.visible = false; add_child(stand_mark)
	var cm := StandardMaterial3D.new(); cm.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; cm.albedo_color = Color(0.45, 0.95, 1.0, 0.75); cm.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA; stand_mark.material_override = cm

# ------------------------------------------------------------------ flow
## Opens one of the screens before a match: title, menu, teams, how, settings.
func front(screen: String, extra := {}) -> void:
	state = FRONT; t = 0.0; Engine.time_scale = 1.0; mode = extra.get("mode", mode); user_bats = true
	show = {"screen": screen}; show.merge(extra); target = 0; errs.clear()
	_people(you(), opp()); _reset_field(); ball_node.visible = false; ring.visible = false; stand_mark.visible = false; cam_pos = Vector3.ZERO
	if screen == "teams":                                    # both sides line up for the camera
		striker.position = Vector3(-1.0, 0, -1.0); striker.rotation.y = 0.35; striker.perform(Moves.partner_wait, 0, 1, 0)
		bowler.position = Vector3(1.0, 0, -1.0); bowler.rotation.y = -0.35; bowler.run_clip("Idle", 1.0, 0.0)
		partner.position = Vector3(30, 0, 60); umpire.visible = false
	else:
		umpire.visible = true
		if screen in ["title", "menu"]: striker.position = Vector3(0.4, 0, 45)
	hud.open(screen)

func start() -> void:
	umpire.visible = true; first = {}; errs.clear(); _save()
	user_bats = {"bat": true, "nets": true, "bowl": false}.get(mode, rng.randf() < 0.5)
	var need := 0
	if mode == "bat": need = rng.randi_range(11, 17) + opts["pace"]
	elif mode == "bowl": need = rng.randi_range(10, 14) + (2 - opts["pace"])
	_innings(need)

func _innings(need: int) -> void:
	runs = 0; wickets = 0; balls = 0; extras = 0; log.clear(); target = need; last_kph = 0.0; last_kind = ""; aim = Vector2(-0.12, -3.4)
	field_name = "Balanced" if mode != "nets" else "Defensive"; _people(bat_team(), bowl_team()); set_field(field_name, true)
	hud.open("play"); _next_ball(); cut = "intro"; cut_t = 0.0
	if mode == "nets": hud.shout("PRACTICE", "As many balls as you like", Hud.GOLD, 2.0)
	elif target > 0 and user_bats: hud.shout("%d TO WIN" % target, "Six balls. Two wickets to lose.", Hud.GOLD, 2.6)
	elif target > 0: hud.shout("DEFEND %d" % (target - 1), "Six balls. Two wickets ends it.", Hud.GOLD, 2.6)
	else: hud.shout("YOU BAT FIRST" if user_bats else "YOU BOWL FIRST", "Make all you can from six balls" if user_bats else "Keep them quiet for six balls", Hud.GOLD, 2.6)

func _reset_field() -> void:
	ground.reset_wickets(); in_hand = null; throw_t = -1.0; cut = ""; settled = false
	striker.roams = false; striker.position = GUARD; striker.rotation.y = -PI / 2; striker.perform(Moves.stance, 0, 1, 0.0)
	partner.roams = false; partner.position = Vector3(1.55, 0, 9.35); partner.rotation.y = PI + 0.25; partner.perform(Moves.partner_wait, 0, 1, 0.0)
	umpire.perform(Moves.umpire_still, 0, 1, 0.3)
	bowler.roams = false; bowler.rotation.y = PI; run_d = 15.5; run_v = 0.0; bowler.position = RELEASE_ROOT + Vector3(0, 0, run_d); bowler.run_clip("Idle", 1.0, 0.0)
	for p: Player in fielders.values(): _post(p)

func _next_ball() -> void:
	if user_bats and mode != "nets": _captain()
	_reset_field(); state = READY; t = 0.0; Engine.time_scale = 1.0
	stroke = {}; hit_path = {}; fate = {}; miss = {}; ai = {}; path = {}; played = false; bounced = false; leapt = false; lifted = false; ft = 0.0; no_ball = false; tap_err = INF
	trail_pts.clear(); ring.visible = not user_bats; stand_mark.visible = false; ball_node.visible = true; in_hand = bowler
	if user_bats:
		plan = Rules.pick_ball(rng, balls if mode != "nets" else rng.randi() % 4, PACE[opts["pace"]][1], target - runs)
		if mode == "nets" and net_len > 0: plan["z"] = [0.0, -5.9, -3.3, 1.2][net_len]; plan["kind"] = ["", "full", "good length", "short"][net_len]
		_release_from(); path = Ball.delivery(plan)
	hud.hint = ""
	if save["played"] < 2 and balls < 2 and mode != "nets":
		hud.hint = "Move into line, then swipe where you want to hit it" if user_bats else "Move the ring to aim, choose a ball, then press BOWL"

## Where the hand will be at the moment of release, from the same keys the bowler will perform.
func _release_from() -> void:
	bowler.poser.solve(Poser.sample(Moves.bowl, Moves.REL))
	var hand: Vector3 = bowler.poser.at["hand_r"]
	hand += (bowler.poser.at["hand_r"] - bowler.poser.at["lowerarm_r"] as Vector3).normalized() * 0.10
	plan["from"] = RELEASE_ROOT + Basis(Vector3.UP, PI) * hand

func _captain() -> void:                                     # the computer moves its field about
	var last: String = log[-1] if log.size() > 0 else ""
	var want := field_name
	if last == "W": want = "Attacking"
	elif last in ["4", "6"] and rng.randf() < 0.6: want = "Defensive"
	elif target > 0 and target - runs <= 6 - balls: want = "Attacking"
	elif rng.randf() < 0.25: want = "Balanced"
	if want != field_name: set_field(want, true); hud.show_chip(want + " field", 3.0)

func wants_touch() -> bool: return user_bats and state in [READY, RUNUP, FLIGHT]
func bowl_touch() -> bool: return not user_bats and state in [READY, RUNUP]
func map_flip() -> float: return -1.0 if opts["cam"] == 1 and user_bats else 1.0

func press_bowl() -> void:
	if state == READY and not user_bats and (cut == "" or cut_t > 0.8): state = RUNUP; t = 0.0; cut = ""; hud.hint = "Tap when the closing ring meets the target" if save["played"] < 2 and balls < 2 else ""

func press_release() -> void:                                # early taps before the leap do nothing
	if state != RUNUP or user_bats or not leapt or tap_err < INF: return
	tap_err = bowler.key_t - TAP_AT; hud.hint = ""
	var w: String = Rules.player_ball(ball_kind, aim, tap_err, RandomNumberGenerator.new(), 1.0)["word"]
	hud.show_timing(w, tap_err / 0.13); sfx.hit("tick", -4.0, 1.3 if w == "PERFECT" else 1.0)

## Seconds until the moment to tap: for the closing ring. Negative once it has gone.
func tap_in() -> float:
	if state != RUNUP: return 9.0
	return TAP_AT - bowler.key_t if leapt else maxf(0.0, run_d - 3.05) / maxf(run_v, 2.0) + TAP_AT

## Seconds until the ideal moment to swipe.
func swipe_in() -> float:
	if path.is_empty() or played: return 9.0
	var back := Rules.best_foot(path["pts"][path["bounce_i"]].z)
	var at := Ball.time_at_z(path, striker.position.z + Rules.STROKES["drive"][1 if back else 0]) - Rules.LEAD
	if state == FLIGHT: return at - ft
	return at + Moves.REL - bowler.key_t if state == RUNUP and leapt else 9.0

func _process(dt: float) -> void:
	t += dt
	match state:
		FRONT: _front(dt)
		READY:
			if cut == "intro":
				cut_t += dt
				if cut_t > 2.7: cut = ""; cam_pos = Vector3.ZERO      # straight to the match view, no drifting across the ground
			if user_bats and t > (0.9 if log.size() > 0 or errs.size() > 0 else 3.3): state = RUNUP; t = 0.0; cut = ""
		RUNUP: _run_up(dt)
		FLIGHT: _flight(dt)
		HIT: _after_hit(dt)
		DEAD:
			_carry(dt)
			if t > (2.3 if cut != "" else 1.1): _finish_ball()
	if wants_touch() and not played: _shuffle(dt)
	else: striker.shuffle = move_toward(striker.shuffle, 0.0, dt * 6.0)
	if bowl_touch() and not leapt: _aim(dt)
	if in_hand: ball_node.position = _hand(in_hand)
	_draw_trail(); _camera(dt); _watch_speed(dt)
	ball_node.scale = Vector3.ONE * clampf(cam.global_position.distance_to(ball_node.position) / 17.0, 1.0, 3.0) if not in_hand else Vector3.ONE

func _aim(dt: float) -> void:
	var s := hud.stick
	aim.x = clampf(aim.x + s.x * absf(s.x) * 0.95 * dt, -1.0, 0.6); aim.y = clampf(aim.y + s.y * absf(s.y) * 6.5 * dt, -8.9, 2.5)
	ring.visible = true; ring.position = Vector3(aim.x, 0.03, aim.y)

func _hand(p: Player) -> Vector3:
	var x := p.sk.global_transform * p.sk.get_bone_global_pose(p.poser.id["hand_r"]); var k := p.sk.global_transform * p.sk.get_bone_global_pose(p.poser.id["middle_01_r"])
	return x.origin.lerp(k.origin, 1.12)

func _shuffle(dt: float) -> void:
	var s := hud.stick; var rate := 1.5 if state != FLIGHT else 0.9
	var mv := Vector3(s.x, 0, s.y if state != FLIGHT else 0.0) * map_flip() * rate * dt      # once the ball is on its way, forward and back pick the foot instead
	striker.position.x = clampf(striker.position.x + mv.x, -0.30, 1.05)
	striker.position.z = clampf(striker.position.z + mv.z, -9.35, -7.7)
	striker.shuffle = move_toward(striker.shuffle, minf(1.0, Vector2(mv.x, mv.z).length() / maxf(dt, 0.001)), dt * 8.0)

func _run_up(dt: float) -> void:
	if not leapt:
		run_v = minf(5.4, 1.6 + t * 3.6); run_d -= run_v * dt
		if run_v > 4.4: bowler.run_clip("Sprint", run_v / 6.0, 0.25)
		else: bowler.run_clip("Jog", run_v / 3.4, 0.25)
		if run_d <= 3.05:
			leapt = true; bowler.perform(Moves.bowl, 0.0, 1.0, 0.14); bowler._from["hip"] += Vector3(0, 0, -run_d); run_d = 0.0
		bowler.position = RELEASE_ROOT + Vector3(0, 0, run_d); sfx.lift = maxf(sfx.lift, 0.55 * (1.0 - run_d / 15.5))
		_foot += run_v * dt
		if _foot > 1.55: _foot = 0.0; sfx.hit("pad", -21.0, randf_range(0.62, 0.72))
		return
	if bowler.key_t > Moves.REL - 0.40 and not lifted: lifted = true; striker.perform(Moves.backlift, 0.0, 1.0, 0.12)
	if user_bats and bowler.key_t > Moves.REL - 0.34 and not ring.visible:
		Engine.time_scale = PACE[opts["pace"]][0]
		var b: Vector3 = path["pts"][path["bounce_i"]]; ring.visible = true; ring.position = Vector3(b.x, 0.03, b.z)
		if opts["pace"] == 0 or mode == "nets":
			var c := Ball.at(path, Ball.time_at_z(path, striker.position.z + 0.45)); stand_mark.visible = true; stand_mark.position = Vector3(clampf(c.x + 0.42, -0.3, 1.05), 0.03, striker.position.z)
	if bowler.key_t < Moves.REL: return
	if not user_bats: _own_ball()
	ft = bowler.key_t - Moves.REL; in_hand = null; state = FLIGHT; t = 0.0; trail_pts.clear()
	hud.show_chip("%s  %d km/h" % [str(plan["kind"]).capitalize(), int(plan["kph"])], 2.6)

func _own_ball() -> void:                                    # the ball the player has just let go of
	var e := tap_err
	if e == INF: e = 0.10 if opts["pace"] == 0 else Rules.NO_BALL + 0.02; hud.show_timing("TOO LATE", 1.0)
	plan = Rules.player_ball(ball_kind, aim, e, rng, 0.94 + Player.TEAM[you()]["bowl"]); no_ball = plan["word"] == "NO BALL"
	if no_ball: hud.shout("NO BALL", "Over the line. One extra run.", Hud.CORAL, 1.5)
	_release_from(); path = Ball.delivery(plan); Engine.time_scale = 0.86
	var b: Vector3 = path["pts"][path["bounce_i"]]; ring.position = Vector3(b.x, 0.03, b.z)
	var homes := _homes()
	ai = Ai.plan(path, {"need": maxi(1, target - runs), "balls": 6 - balls, "wickets_left": 2 - wickets, "target": target, "level": opts["pace"], "last_kph": last_kph, "repeat": last_kind == ball_kind, "homes": homes, "x": striker.position.x, "z": striker.position.z}, rng)
	last_kph = plan["kph"]; last_kind = ball_kind

func _homes() -> Dictionary:
	var h := {}
	for n in fielders: h[n] = Vector2(fielders[n].position.x, fielders[n].position.z)
	h["bowler"] = Vector2(RELEASE_ROOT.x, RELEASE_ROOT.z - 1.8); return h

func _flight(dt: float) -> void:
	ft += dt
	ball_node.position = Ball.at(path, ft); ball_node.rotate_object_local(Vector3.RIGHT, -dt * 40.0)
	var tb: float = path["bounce_i"] * Ball.STEP
	if ft >= tb and not bounced: bounced = true; ring.visible = false; sfx.hit("bounce", -7.0, randf_range(0.95, 1.05))
	if not user_bats and not played: _computer_bats(dt)
	if played and stroke["contact"] != "none":
		if ft >= stroke["tc"]: _contact()
		return
	if miss.is_empty() and Ball.time_at_z(path, striker.position.z + 0.3) <= ft: miss = Rules.beaten(path, striker.position.x, striker.position.z, played)
	if not miss.is_empty() and ft >= miss["t"]: _missed()

func _computer_bats(dt: float) -> void:
	if ft > 0.10: striker.position.x = move_toward(striker.position.x, ai["x"], 1.5 * dt); striker.shuffle = 1.0 if absf(striker.position.x - ai["x"]) > 0.02 else 0.0
	if not ai["play"]: return
	var pr := Ball.at(path, Ball.time_at_z(path, striker.position.z + 0.45))
	var kind := Rules.pick_stroke(ai["angle"], pr.y, striker.position.x - pr.x, ai["loft"], ai["tap"])
	if ft + Rules.LEAD - Ball.time_at_z(path, striker.position.z + Rules.STROKES[kind][1 if ai["back"] else 0]) >= ai["err"]: _swing(ai["angle"], ai["loft"], ai["tap"], ai["soft"], -1 if ai["back"] else 1)

func _on_swipe(dir: Vector2, tap: bool) -> void:
	if not user_bats or state != FLIGHT or played or ft < 0.05: return
	var g := Vector3(dir.x, 0, dir.y) * map_flip()              # screen up is away from the camera
	var push := hud.stick.y * map_flip()                       # towards the bowler is forward
	_swing(rad_to_deg(atan2(-g.x, g.z)) if not tap else 0.0, hud.loft and not tap, tap, false, 1 if push > 0.4 else (-1 if push < -0.4 else 0))

## foot: 1 forward, -1 back, 0 let the batter choose (nearly as good as choosing right).
func _swing(angle: float, loft: bool, tap: bool, soft: bool, foot: int) -> void:
	played = true; hud.hint = ""; stand_mark.visible = false
	var bz: float = path["pts"][path["bounce_i"]].z
	var back := Rules.best_foot(bz) if foot == 0 else foot < 0
	var fit := Rules.foot_fit(back, bz) * (0.90 if foot == 0 else 1.0)
	var probe := Ball.at(path, maxf(ft, Ball.time_at_z(path, striker.position.z + 0.45)))
	var kind := Rules.pick_stroke(angle, probe.y, striker.position.x - probe.x, loft, tap)
	var tc := Ball.time_at_z(path, striker.position.z + Rules.STROKES[kind][1 if back else 0]); var c := Ball.at(path, tc)
	var err: float = ft + Rules.LEAD - tc - (opts["lag"] * 0.001 if user_bats else 0.0); var win: float = PACE[opts["pace"]][2] if user_bats else 0.11
	if user_bats: win *= 1.0 + Player.TEAM[you()]["bat"]
	if mode == "nets" and not tap: errs.append(err)
	if errs.size() > 12: errs.pop_front()
	stroke = Rules.strike(kind, {"angle": angle, "err": err, "wide": striker.position.x - c.x, "height": c.y, "loft": loft, "soft": soft, "fit": fit, "window": win}, rng)
	stroke["tc"] = maxf(tc, ft + 0.02); stroke["kind"] = kind; stroke["angle"] = angle; stroke["loft"] = loft; stroke["back"] = back
	var hits: bool = stroke["contact"] != "none"
	var tswing := maxf(tc - ft, 0.06) if hits else Rules.LEAD
	var lo: float = Rules.STROKES[kind][2]; var hi: float = Rules.STROKES[kind][3]
	var at_ball := c if hits else Vector3(striker.position.x - clampf(striker.position.x - c.x, lo, hi), clampf(c.y, 0.25, 1.3), c.z)
	var loc := Vector3(at_ball.z - striker.position.z, clampf(at_ball.y, 0.10, 1.75), striker.position.x - at_ball.x)
	if stroke["contact"] == "edge": loc.z += 0.055                  # bat just outside the line
	striker.perform(Moves.shot(kind, loc, tswing, clampf(angle, -120, 130), loft, back, soft), 0.0, 1.0, 0.07); sfx.hit("swish", -12.0)
	if not user_bats: return
	var word: String = stroke["word"]
	if stroke["suit"] <= 0.35 and not (not hits and absf(err) > win): word = "REACHING" if hits else "OUT OF REACH"
	elif fit < 0.75 and word in ["PERFECT", "GOOD"]: word = "WRONG FOOT"
	hud.show_timing(word, err / win)

const NAMES := {"drive": ["Straight drive", "Cover drive", "On drive"], "loft": ["Down the ground", "Over cover", "Over mid-on"], "cut": ["Cut", "Cut", "Cut"], "late cut": ["Late cut", "Late cut", "Late cut"], "pull": ["Pull", "Pull", "Pull"], "flick": ["Flick", "Flick", "Flick off the pads"], "defend": ["Defended", "Defended", "Defended"]}

func _contact() -> void:
	state = HIT; t = 0.0; ht = 0.0; Engine.time_scale = 1.0
	hit_path = Ball.hit(ball_node.position, stroke["vel"])
	fate = Rules.field(hit_path, _homes(), rng)
	hit_dir = Vector3(stroke["vel"].x, 0, stroke["vel"].z).normalized()
	match stroke["contact"]:
		"middle": sfx.hit("bat_sweet", 0.0, randf_range(0.97, 1.04)); shake = 0.05; sfx.buzz(28); sfx.lift = 0.9
		"ok", "soft": sfx.hit("bat_ok", -5.0 if stroke["contact"] == "ok" else -12.0)
		"edge": sfx.hit("edge", -3.0)
	if stroke["contact"] != "edge":
		var a: float = stroke["angle"]; hud.show_chip(("Back-foot " if stroke["back"] and stroke["kind"] == "drive" else "") + (NAMES[stroke["kind"]][0 if absf(a) < 22 else (1 if a > 0 else 2)] if not (stroke["back"] and stroke["kind"] == "drive") else "drive"))
	else: hud.show_chip("Edged!")
	trail_pts.clear()
	# fielders set off
	bowler.top_speed = 6.0
	for n in fielders:
		var p: Player = fielders[n]
		if n == fate["by"]: _send(p, fate["at"], fate["t"])
		elif fate["what"] in ["four"] and p.position.distance_to(fate["at"]) < 38: _send(p, fate["at"].limit_length(60), fate["t"] + 0.5)
		elif n == "keeper" and fate["by"] != "slip": p.go_to(Vector3(0.0, 0, -10.9), 5.0)
	if fate["by"] == "bowler": bowler.roams = true; _send(bowler, fate["at"], fate["t"])
	if fate["runs"] in [1, 2, 3] or fate["what"] in ["four"] : _set_running(true)

func _send(p: Player, at: Vector3, secs: float) -> void:
	var to := Vector3(at.x, 0, at.z); var gap := to - p.position; gap.y = 0
	var stop := to - gap.normalized() * 0.42 if gap.length() > 0.5 else p.position + gap * 0.2
	p.go_to(stop, clampf(gap.length() / maxf(0.3, secs - 0.25), 2.0, 7.4)); p.face_at = to

func _set_running(on: bool) -> void:
	for p: Player in [striker, partner]:
		p.roams = on; p.legs = maxi(1, fate["runs"]) if fate["what"] != "four" else 1
	striker.goal = Vector3(1.15, 0, 8.4); partner.goal = Vector3(-1.45, 0, -8.4)
	striker.top_speed = 6.3; partner.top_speed = 6.3; striker.wait = 0.45; partner.wait = 0.2

func _after_hit(dt: float) -> void:
	ht += dt
	if not settled:
		ball_node.position = Ball.hit_at(hit_path, ht); ball_node.rotate_object_local(Vector3.RIGHT, -dt * 25.0)
	var w: String = fate["what"]
	if mode == "nets" and ht > 2.0: _score_ball(0, "net"); return
	if w in ["four", "six"]:
		if w == "six" and ht > 0.8: ground.excite(1.0)
		if ht >= fate["t"] + (0.05 if w == "four" else -0.2) and not has_meta("roared"):
			set_meta("roared", true); ground.excite(1.0); sfx.hit("roar", -2.0 if w == "six" else -5.0); sfx.hit("clap", -8.0)
			hud.shout("SIX!" if w == "six" else "FOUR!", _comment(w), Hud.GOLD if user_bats else Hud.CORAL, 2.6)
		if ht > fate["t"] + 1.15: _score_ball(fate["runs"], w)
		return
	if not settled and ht >= fate["t"]:
		settled = true
		var p: Player = bowler if fate["by"] == "bowler" else fielders[fate["by"]]
		p.rotation.y = atan2(-p.position.x, -9.0 - p.position.z)      # square up to the ball
		var loc := p.global_transform.affine_inverse() * ball_node.position
		p.speed = 0.0; p.goal = p.position; p.roams = false
		if w == "catch":
			in_hand = p; p.perform(Moves.catch_at(loc), 0.0, 1.0, 0.08); sfx.hit("ooh", -4.0); sfx.hit("pad", -8.0)
			hud.shout("CAUGHT!", "Caught and bowled" if fate["by"] == "bowler" else "Taken at %s" % _place_name(fate["by"]), Hud.CORAL if user_bats else Hud.GOLD, 2.4); striker.roams = false; partner.roams = false
		else:
			if w == "drop": hud.shout("DROPPED!", "A life for the batter", Hud.GOLD if user_bats else Hud.CORAL, 1.8); sfx.hit("ooh", -5.0); ground.excite(0.4)
			in_hand = p; p.perform(Moves.fielder_pick, 0.0, 1.0, 0.10)
	if settled and w != "catch":
		var since: float = ht - fate["t"]
		if in_hand and since > 0.42 and fate["by"] != "keeper":
			throw_from = _hand(in_hand); in_hand = null; throw_t = 0.0; throw_len = maxf(0.35, throw_from.distance_to(Vector3(0, 1, -10.5)) / 27.0)
		if throw_t >= 0.0: _carry(dt)
		var arrived := since > (0.42 + throw_len if throw_t >= 0.0 else 0.8)
		if arrived and _all_home(): _score_ball(fate["runs"], "run")
	elif settled and ht > fate["t"] + 0.9: _score_ball(0, "W" if not no_ball else "run")

func _place_name(n: String) -> String: return {"keeper": "the wicket", "bowler": "the bowler's end", "slip": "slip"}.get(n, n)
func _all_home() -> bool: return ht > fate["t"] + 3.0 or (striker.legs <= 0 and partner.legs <= 0) or fate["runs"] == 0

func _carry(dt: float) -> void:                              # the throw back to the keeper
	if throw_t < 0.0: return
	throw_t += dt; var u := minf(1.0, throw_t / throw_len); var to := Vector3(0.05, 0.95, -10.55)
	ball_node.position = throw_from.lerp(to, u) + Vector3(0, sin(u * PI) * throw_len * throw_len * 1.2, 0)

func _comment(w: String) -> String:
	var a: Array = {"six": ["Into the crowd!", "That has gone miles", "Clean as a whistle"], "four": ["Beats the field", "Races away to the rope", "No one is stopping that"]}[w]
	return a[rng.randi() % a.size()]

func _missed() -> void:
	Engine.time_scale = 1.0; var w: String = miss["what"]; state = DEAD; t = 0.0; var bad := Hud.CORAL if user_bats else Hud.GOLD; stand_mark.visible = false
	if w == "wide" and mode == "nets": w = "through"
	match w:
		"bowled":
			ground.break_wicket("bat", Vector3(0, 0, -9), miss["at"].x); sfx.hit("stumps", 0.0); sfx.hit("ooh", -4.0); sfx.buzz(70); ball_node.position = miss["at"]
			hud.shout("BOWLED!", "Through the gate" if played else "Left alone, and it hit", bad, 2.2); _out(); ground.excite(0.35)
		"lbw":
			sfx.hit("pad", -2.0); sfx.hit("ooh", -5.0); hud.shout("OUT, LBW", "Dead in front", bad, 2.2); _out()
		"pad": sfx.hit("pad", -4.0); hud.show_chip("Off the pads"); _log(0, "0")
		"wide": extras += 1; runs += 1; log.append("wd"); hud.shout("WIDE", "One extra run, and the ball again", Hud.CREAM, 1.6); (fielders["keeper"] as Player).perform(Moves.keeper_take, 0.05, 1.0, 0.06); in_hand = fielders["keeper"]
		_:
			(fielders["keeper"] as Player).perform(Moves.keeper_take, 0.05, 1.0, 0.06); in_hand = fielders["keeper"]; sfx.hit("pad", -12.0, 1.2)
			hud.show_chip("Beaten!" if played else "Left alone"); _log(0, "0")
	if w in ["bowled", "lbw", "pad"]: throw_from = ball_node.position; miss["drop"] = true; ball_node.position.y = maxf(ball_node.position.y, Ball.R)

func _out() -> void:
	if mode == "nets" or no_ball: _log(0, "0"); return
	wickets += 1; _log(0, "W"); cut = "out" if user_bats else "bowler"; cut_t = -0.9
	if not user_bats: save["wickets"] += 1; sfx.hit("roar", -7.0)
	bowler.perform(Moves.cheer, 0.0, 1.0, 0.25); umpire.perform(Moves.umpire_out, 0.0, 1.0, 0.2)

func _log(r: int, s: String) -> void:
	if mode == "nets": return
	runs += r
	if no_ball: runs += 1; extras += 1; log.append("nb"); return
	balls += 1; log.append(s)

func _score_ball(r: int, w: String) -> void:
	if mode == "nets": w = "net"
	if has_meta("roared"): remove_meta("roared")
	state = DEAD; t = 0.0; settled = true
	match w:
		"six": _log(6, "6"); save["sixes"] += 1 if user_bats else 0; umpire.perform(Moves.umpire_six, 0, 1, 0.2); cut = "umpire"; cut_t = 0.0
		"four": _log(4, "4"); umpire.perform(Moves.umpire_four, 0, 1, 0.2); cut = "umpire"; cut_t = 0.0
		"W":
			wickets += 1; _log(0, "W"); cut = "catch"; cut_t = 0.0; save["wickets"] += 0 if user_bats else 1; bowler.roams = false; bowler.perform(Moves.cheer, 0, 1, 0.2)
		"net": pass
		_: _log(r, str(r)); if r > 0: sfx.hit("clap", -14.0)

func _finish_ball() -> void:
	if mode == "nets": _next_ball()
	elif (target > 0 and runs >= target) or balls >= 6 or wickets >= 2: _end()
	else: _next_ball()

func _end() -> void:
	t = 0.0; stand_mark.visible = false; ring.visible = false
	if mode == "full" and first.is_empty():                    # change over
		state = BREAK; first = {"team": bat_team(), "runs": runs, "wickets": wickets, "user": user_bats}
		_reset_field(); ball_node.visible = false; hud.show_break(); return
	state = OVER; var tie := runs == target - 1; var won := (runs >= target) == user_bats and not tie
	save["played"] += 1
	if won: save["won"] += 1; save["streak"] += 1; save["best_streak"] = maxi(save["best_streak"], save["streak"]); ground.excite(1.6); sfx.hit("roar", -2.0)
	else: save["streak"] = 0
	_save(); _reset_field(); ball_node.visible = false
	if user_bats: striker.perform(Moves.bat_raise if won else Moves.dejected, 0.0, 0.8, 0.0)
	else: bowler.position = GUARD; bowler.rotation.y = 0.5; bowler.perform(Moves.cheer if won else Moves.umpire_still, 0.0, 1.0, 0.0); striker.position = Vector3(3, 0, -15)
	hud.show_result(won, tie)

func second_innings() -> void: user_bats = not user_bats; _innings(first["runs"] + 1)

func suit_timing() -> void:                                   # practice: shift the timing to suit this player and phone
	if errs.size() < 3: hud.show_chip("Play three shots first"); return
	var s := 0.0
	for e in errs: s += e
	opts["lag"] = clampi(opts["lag"] + int(s / maxi(1, errs.size()) * 1000.0), -90, 120); errs.clear(); _save()
	hud.show_chip("Timing moved to suit you", 2.6)

# ------------------------------------------------------------------ front screens: a live picture behind each
const LESSON_SHOT := {"straight": ["drive", 0.0, Vector3(0.70, 0.34, 0.36)], "cover": ["drive", 38.0, Vector3(0.66, 0.34, 0.52)], "cut": ["cut", 82.0, Vector3(0.10, 0.85, 0.98)], "late": ["late cut", 135.0, Vector3(-0.2, 0.75, 0.90)],
	"pull": ["pull", -85.0, Vector3(0.44, 1.12, 0.50)], "flick": ["flick", -60.0, Vector3(0.50, 0.50, 0.14)], "loft": ["loft", 0.0, Vector3(0.72, 0.45, 0.38)], "block": ["defend", 0.0, Vector3(0.60, 0.50, 0.38)]}

func lesson(id: String, ball: bool) -> void: show["lesson"] = id; show["ball"] = ball; show["clock"] = 0.0; show["stage"] = 0; _reset_field()

func _front(dt: float) -> void:
	if show["screen"] != "how" or not show.has("lesson"): return
	show["clock"] += dt; var c: float = show["clock"]
	if show["ball"]:                                          # bowling lessons: the leap and release, over and over
		bowler.position = GUARD + Vector3(-0.6, 0, 2.0); bowler.rotation.y = PI * 0.72; striker.position = Vector3(20, 0, 60)
		if show["stage"] == 0: show["stage"] = 1; bowler.perform(Moves.bowl, 0.0, 0.55, 0.0)
		ball_node.visible = bowler.key_t < Moves.REL; ball_node.position = _hand(bowler); ball_node.scale = Vector3.ONE
		if c > 3.6: show["clock"] = 0.0; show["stage"] = 0
		return
	bowler.position = RELEASE_ROOT + Vector3(0, 0, 14)
	var l: Array = LESSON_SHOT.get(show["lesson"], LESSON_SHOT["straight"]); var hit := 1.35
	if show["stage"] == 0: show["stage"] = 1; striker.perform(Moves.stance, 0, 1, 0.2)
	if show["stage"] == 1 and c > 0.55: show["stage"] = 2; striker.perform(Moves.backlift, 0, 0.9, 0.15)
	if show["stage"] == 2 and c > hit - 0.34: show["stage"] = 3; striker.perform(Moves.shot(l[0], l[2], 0.20, l[1], l[0] == "loft", show["lesson"] == "back"), 0.0, 0.6, 0.1)
	var at := striker.position + Vector3(-l[2].z, l[2].y, l[2].x); ball_node.visible = c > hit - 0.8 and c < hit + 1.0; ball_node.scale = Vector3.ONE * 1.3
	if c < hit: ball_node.position = at + Vector3(0.0, 0.0, 9.0) * (hit - c)
	else: ball_node.position = at + (Rules.heading(l[1]) + Vector3(0, 0.75 if l[0] == "loft" else 0.0, 0)) * (c - hit) * (14.0 if l[0] != "defend" else 2.0); ball_node.position.y = maxf(ball_node.position.y - 4.0 * (c - hit) * (c - hit), Ball.R)
	if c > 3.2: show["clock"] = 0.0; show["stage"] = 0

# ------------------------------------------------------------------ pictures
func _draw_trail() -> void:
	var im: ImmediateMesh = trail.mesh; im.clear_surfaces()
	if not ball_node.visible or in_hand or state not in [FLIGHT, HIT]: trail_pts.clear(); return
	trail_pts.append(ball_node.position)
	while trail_pts.size() > 22: trail_pts.remove_at(0)
	if trail_pts.size() < 3: return
	im.surface_begin(Mesh.PRIMITIVE_TRIANGLE_STRIP)
	for i in trail_pts.size():
		var a := trail_pts[maxi(i - 1, 0)]; var b := trail_pts[mini(i + 1, trail_pts.size() - 1)]; var p := trail_pts[i]
		var side := (b - a).cross(cam.global_position - p)
		side = side.normalized() if side.length() > 1e-5 else Vector3.RIGHT
		var u := float(i) / trail_pts.size(); var wd := Ball.R * u * clampf(cam.global_position.distance_to(p) / 24.0, 0.8, 2.4)
		im.surface_set_color(Color(1, 0.96, 0.82, u * 0.42)); im.surface_add_vertex(p + side * wd); im.surface_set_color(Color(1, 0.96, 0.82, u * 0.42)); im.surface_add_vertex(p - side * wd)
	im.surface_end()

func _camera(dt: float) -> void:
	var p := Vector3(0.0, 5.7, 24.5); var a := Vector3(0.0, 0.10, -8.8); var f := 11.6; var snap := false
	if state == READY or state == RUNUP:                       # wide on the run-up, then in on the batter
		var w := clampf((run_d - 2.0) / 9.0, 0.0, 1.0) if not leapt else 0.0
		w = w * w * (3.0 - 2.0 * w)
		if user_bats: p = p.lerp(Vector3(-1.6, 6.3, 31.0), w); a = a.lerp(Vector3(-0.2, 1.0, 0.0), w); f = lerpf(f, 21.0, w)
		else: p = p.lerp(Vector3(0.5, 6.6, 31.5), w); a = Vector3(0, 0.1, -7.2).lerp(Vector3(0.0, 0.6, -1.0), w); f = lerpf(12.6, 19.0, w)
	if opts["cam"] == 1 and user_bats: p = Vector3(-0.30, 2.95, -16.0); a = Vector3(0.05, 0.25, 0.0); f = 33.0
	if cut == "intro" and state == READY:                       # a look at the player before the first ball
		var who := striker if user_bats else bowler; var w := cut_t * 0.16
		p = who.position + Vector3(-2.6 * cos(w + 0.5), 1.15 + cut_t * 0.10, (2.9 if user_bats else -3.1) * sin(w + 0.75)); a = who.position + Vector3(0, 1.22, 0); f = 38.0; snap = true
	match state:
		FRONT: var c := _front_view(); p = c[0]; a = c[1]; f = c[2]; snap = show["screen"] != "teams" or t < 0.1
		OVER, BREAK:
			var w := t * 0.12; p = GUARD + Vector3(-3.6 * cos(w - 0.25), 1.35, 3.0 + 1.2 * sin(w)); a = GUARD + Vector3(-0.2, 1.25, -1.25); f = 40.0; snap = true
			if state == BREAK: p = Vector3(-14 + t, 7.5, 34); a = Vector3(6, 2.5, -20); f = 46.0
		HIT, DEAD:
			if cut != "":
				if state == DEAD: cut_t += dt
				if cut_t >= 0.0:
					match cut:
						"umpire": p = umpire.position + Vector3(-1.3, 1.75, -4.6); a = umpire.position + Vector3(0, 1.75, 0); f = 38.0
						"bowler": p = bowler.position + Vector3(-1.2, 1.5, -4.2); a = bowler.position + Vector3(0.2, 1.45, 0); f = 40.0
						"out": p = striker.position + Vector3(-1.9, 1.5, 4.8); a = striker.position + Vector3(-0.1, 1.30, 0); f = 40.0
						"catch": var c := (in_hand.position if in_hand else bowler.position); p = c + (Vector3(0, 0, -9) - c).normalized() * 5.2 + Vector3(0, 1.7, 0); a = c + Vector3(0, 1.6, 0); f = 40.0
					if cut_t - dt < 0.0 or t <= dt * 1.5: snap = true
			elif not hit_path.is_empty() and (stroke["vel"] as Vector3).length() > 11.0 and ht > 0.10:
				var b := ball_node.position
				var back := hit_dir * (11.0 + minf(ht, 3.0) * 1.5)
				p = Vector3(b.x, 0, b.z) - back; p = p.limit_length(Ground.edge(Vector2(p.x, p.z)) - 9.0); p.y = 3.4 + b.y * 0.55 + minf(ht, 2.0) * 1.2; a = b + hit_dir * 2.0; a.y = maxf(b.y * 0.85, 0.8); f = 44.0
				if ht - dt <= 0.10: snap = true; p = striker.position - hit_dir * 7.5 + Vector3(0, 2.9, 0) + hit_dir.cross(Vector3.UP) * 1.2
	if snap or cam_pos == Vector3.ZERO or (state == READY and t < 0.1): cam_pos = p; cam_at = a; cam.fov = f
	else:
		var k := 1.0 - exp(-dt * (4.5 if state == HIT else 7.0)); var k2 := 1.0 - exp(-dt * 9.0)
		cam_pos = cam_pos.lerp(p, k); cam_at = cam_at.lerp(a, k2); cam.fov = lerpf(cam.fov, f, k)
	shake = move_toward(shake, 0.0, dt * 0.2)
	cam.look_at_from_position(cam_pos + Vector3(randf_range(-1, 1), randf_range(-1, 1), 0) * shake * 0.4, cam_at)

func _front_view() -> Array:
	match show["screen"]:
		"teams": return [Vector3(0, 1.45, 3.9), Vector3(0, 1.02, -1.0), 38.0]
		"how":
			if show.get("ball", false): return [GUARD + Vector3(-3.9, 1.7, -2.4), GUARD + Vector3(-0.2, 1.05, 1.9), 42.0]
			return [GUARD + Vector3(-3.0, 1.9, 4.2), GUARD + Vector3(0.38, 1.0, -0.58), 38.0]
	var w := t * 0.05 + 0.6
	return [Vector3(sin(w) * 9.0 + 2.0, 2.4, cos(w) * 7.0 - 4.0), Vector3(-2.6 * cos(w), 1.5, -9.0 + 2.6 * sin(w)), 50.0]

# ------------------------------------------------------------------ keeping it smooth on slower phones
var _slow := 0.0; var _frames := 0; var _grade := 0
func _set_grade(g: int) -> void:
	_grade = g; var tall := float(DisplayServer.window_get_size().y)
	get_viewport().scaling_3d_scale = clampf([1000.0, 760.0, 600.0, 600.0][g] / maxf(tall, 1.0), 0.45, 1.0)
	ground.sun.directional_shadow_max_distance = [95.0, 70.0, 45.0, 45.0][g]
	# Shadows stay on even at the lightest setting: this renderer lights a scene without them much darker.
	RenderingServer.directional_shadow_atlas_set_size([2048, 2048, 1536, 1024][g], true)
	ground.sun.directional_shadow_mode = DirectionalLight3D.SHADOW_PARALLEL_2_SPLITS if g < 3 else DirectionalLight3D.SHADOW_ORTHOGONAL
	ground.crowd.visible_instance_count = int(ground.crowd.instance_count * [1.0, 0.8, 0.6, 0.45][g])
func _watch_speed(dt: float) -> void:
	if pilot: return
	_slow += dt / Engine.time_scale; _frames += 1
	if _slow >= 3.0:
		if _frames / _slow < 42.0 and _grade < 3 and Time.get_ticks_msec() > 6000: _set_grade(_grade + 1)
		_slow = 0.0; _frames = 0

func _notification(what: int) -> void:
	if what == NOTIFICATION_WM_GO_BACK_REQUEST:
		if state == FRONT and show["screen"] in ["title", "menu"]: get_tree().quit()
		else: front("menu")
