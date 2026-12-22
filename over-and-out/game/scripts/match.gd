extends Node3D
## One over of batting: runs the ball from the bowler's mark to the scorebook.

enum { MENU, READY, RUNUP, FLIGHT, HIT, DEAD, OVER }
const PACE := [[0.66, 0.82, 0.135], [0.80, 0.88, 0.110], [0.94, 0.97, 0.088]]      # game speed, bowling speed, timing window
const RELEASE_ROOT := Vector3(-0.62, 0, 8.95)
const GUARD := Vector3(0.36, 0, -8.80)

var state := MENU
var t := 0.0                      # seconds in this state
var opts := {"pace": 1, "cam": 1, "sound": 0}
var save := {"played": 0, "won": 0, "streak": 0, "best_streak": 0, "sixes": 0}
var target := 12; var runs := 0; var wickets := 0; var balls := 0; var extras := 0; var log: Array[String] = []
var ground: Ground; var hud: Hud; var sfx: Sfx
var striker: Player; var partner: Player; var bowler: Player; var umpire: Player; var fielders := {}
var ball_node: MeshInstance3D; var trail: MeshInstance3D; var ring: MeshInstance3D
var cam: Camera3D
var rng := RandomNumberGenerator.new()
var plan := {}; var path := {}; var ft := 0.0                # this delivery, and time since release
var stroke := {}; var hit_path := {}; var ht := 0.0; var fate := {}; var miss := {}
var played := false; var bounced := false; var settled := false; var in_hand: Player = null
var throw_from := Vector3.ZERO; var throw_t := -1.0; var throw_len := 0.6
var trail_pts: PackedVector3Array = []
var cut := ""; var cut_t := 0.0; var shake := 0.0; var hit_dir := Vector3.BACK
var cam_pos := Vector3.ZERO; var cam_at := Vector3.ZERO
var auto := ""; var sloppy := 0.0; var auto_err := 0.0
var run_d := 0.0; var leapt := false; var lifted := false

func _ready() -> void:
	rng.randomize(); Moves.setup(); _load()
	DisplayServer.screen_set_keep_on(true)
	for a in OS.get_cmdline_user_args():
		if a.begins_with("--auto="): auto = a.trim_prefix("--auto="); rng.seed = 12; RenderingServer.render_loop_enabled = false
		if a.begins_with("--seed="): rng.seed = int(a.trim_prefix("--seed="))
		if a.begins_with("--sloppy="): sloppy = float(a.trim_prefix("--sloppy="))
		if a.begins_with("--cam="): opts["cam"] = int(a.trim_prefix("--cam="))
	seed(rng.seed)
	ground = Ground.new(); add_child(ground)
	sfx = Sfx.new(); add_child(sfx); sfx.set_on(opts["sound"] == 0)
	_people(); _ball()
	cam = Camera3D.new(); cam.far = 900.0; cam.near = 0.15; add_child(cam)
	var layer := CanvasLayer.new(); add_child(layer)
	hud = Hud.new(); hud.m = self; layer.add_child(hud)
	hud.play_pressed.connect(_on_play); hud.swiped.connect(_on_swipe)
	hud.option_changed.connect(func(): sfx.set_on(opts["sound"] == 0); _save())
	_set_grade(0); to_menu()

func _load() -> void:
	var c := ConfigFile.new()
	if c.load("user://over.cfg") == OK:
		for k in save: save[k] = c.get_value("stats", k, save[k])
		for k in opts: opts[k] = clampi(c.get_value("opts", k, opts[k]), 0, 2 if k == "pace" else 1)
func _save() -> void:
	if auto != "": return
	var c := ConfigFile.new()
	for k in save: c.set_value("stats", k, save[k])
	for k in opts: c.set_value("opts", k, opts[k])
	c.save("user://over.cfg")

func _people() -> void:
	striker = Player.make(Player.Role.BATTER, "herons", 0); partner = Player.make(Player.Role.BATTER, "herons", 1)
	bowler = Player.make(Player.Role.BOWLER, "kites", 1); umpire = Player.make(Player.Role.UMPIRE, "umpire", 2)
	for p in [striker, partner, bowler, umpire]: add_child(p)
	umpire.position = Vector3(0.35, 0, 12.4); umpire.rotation.y = PI; umpire.perform(Moves.umpire_still, 0, 1, 0)
	var i := 0
	for n in Rules.FIELD:
		var p := Player.make(Player.Role.KEEPER if n == "keeper" else Player.Role.FIELDER, "kites", i % 3); add_child(p)
		p.home = Vector3(Rules.FIELD[n].x, 0, Rules.FIELD[n].y); p.position = p.home; p.goal = p.home; p.face_at = Vector3(0, 0, -9)
		p.rotation.y = atan2(-p.home.x, -9 - p.home.z); p.scale = Vector3.ONE * (0.97 + 0.012 * (i % 5)); p.settle(); p.key_t = i * 0.37
		fielders[n] = p; i += 1

func _ball() -> void:
	var s := SphereMesh.new(); s.radius = Ball.R * 1.12; s.height = s.radius * 2; s.radial_segments = 20; s.rings = 10
	var sh := Shader.new(); sh.code = """
shader_type spatial;
varying vec3 o;
void vertex() { o = normalize(VERTEX); }
void fragment() {
	float seam = smoothstep(0.17, 0.12, abs(o.y)); float st = step(0.5, fract(atan(o.z, o.x) * 9.0)) * step(0.03, abs(o.y));
	ALBEDO = mix(vec3(0.95, 0.94, 0.90), vec3(0.72, 0.10, 0.08), seam * st); ROUGHNESS = 0.35; EMISSION = ALBEDO * 0.22;
}"""
	var m := ShaderMaterial.new(); m.shader = sh
	ball_node = MeshInstance3D.new(); ball_node.mesh = s; ball_node.material_override = m; add_child(ball_node)
	trail = MeshInstance3D.new(); trail.mesh = ImmediateMesh.new(); trail.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(trail)
	var tm := StandardMaterial3D.new(); tm.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; tm.vertex_color_use_as_albedo = true; tm.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA; tm.cull_mode = BaseMaterial3D.CULL_DISABLED; trail.material_override = tm
	var rm := TorusMesh.new(); rm.inner_radius = 0.15; rm.outer_radius = 0.225; rm.rings = 28; rm.ring_segments = 5
	ring = MeshInstance3D.new(); ring.mesh = rm; ring.scale.y = 0.3; ring.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(ring)
	var gm := StandardMaterial3D.new(); gm.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED; gm.albedo_color = Color("ffc428"); ring.material_override = gm; ring.visible = false

# ------------------------------------------------------------------ flow
func to_menu() -> void:
	state = MENU; t = 0.0; Engine.time_scale = 1.0; _reset_field(); hud.show_menu(true); ball_node.visible = false

func _on_play() -> void:
	if save["played"] == 0 and auto == "" and not has_meta("told"):
		set_meta("told", true); hud.show_how(true); return
	runs = 0; wickets = 0; balls = 0; extras = 0; log.clear(); target = rng.randi_range(11, 17) + opts["pace"]
	hud.show_menu(false); _next_ball()
	hud.shout("%d TO WIN" % target, "Six balls. Two wickets to lose.", Hud.GOLD, 2.4)

func _reset_field() -> void:
	ground.reset_wickets(); in_hand = null; throw_t = -1.0; cut = ""; settled = false
	striker.roams = false; striker.position = GUARD; striker.rotation.y = -PI / 2; striker.perform(Moves.stance, 0, 1, 0.0)
	partner.roams = false; partner.position = Vector3(1.55, 0, 9.35); partner.rotation.y = PI + 0.25; partner.perform(Moves.partner_wait, 0, 1, 0.0)
	umpire.perform(Moves.umpire_still, 0, 1, 0.3)
	bowler.roams = false; bowler.rotation.y = PI; run_d = 15.5; bowler.position = RELEASE_ROOT + Vector3(0, 0, run_d); bowler.run_clip("Idle", 1.0, 0.0)
	for p: Player in fielders.values(): p.position = p.home; p.goal = p.home; p.face_at = Vector3(0, 0, -9); p.speed = 0.0; p.rotation.y = atan2(-p.home.x, -9.0 - p.home.z); p.settle()

func _next_ball() -> void:
	_reset_field(); state = READY; t = 0.0; Engine.time_scale = 1.0
	auto_err = clampf(rng.randfn(0.0, sloppy), -0.2, 0.19)
	stroke = {}; hit_path = {}; fate = {}; miss = {}; played = false; bounced = false; leapt = false; lifted = false; ft = 0.0; trail_pts.clear(); ring.visible = false
	var pc: Array = PACE[opts["pace"]]
	plan = Rules.pick_ball(rng, balls, pc[1], target - runs)
	# where the hand will be at the moment of release, from the same keys the bowler will perform
	bowler.poser.solve(Poser.sample(Moves.bowl, Moves.REL))
	var hand: Vector3 = bowler.poser.at["hand_r"] + (bowler.poser.turn["hand_r"] as Basis) * Vector3(0, 0, 0)
	hand += (bowler.poser.at["hand_r"] - bowler.poser.at["lowerarm_r"] as Vector3).normalized() * 0.10
	plan["from"] = RELEASE_ROOT + Basis(Vector3.UP, PI) * hand
	path = Ball.delivery(plan)
	ball_node.visible = true; in_hand = bowler
	hud.hint = "Move into line, then swipe as the ball reaches the bat" if save["played"] == 0 and balls < 2 else ""

func wants_touch() -> bool: return state in [READY, RUNUP, FLIGHT]

func map_flip() -> float: return 1.0 if opts["cam"] == 0 else -1.0

func _process(dt: float) -> void:
	t += dt
	match state:
		READY:
			if t > (1.5 if log.size() > 0 else 2.6): state = RUNUP; t = 0.0
		RUNUP: _run_up(dt)
		FLIGHT: _flight(dt)
		HIT: _after_hit(dt)
		DEAD:
			_carry(dt)
			if t > (2.3 if cut != "" else 1.5): _finish_ball()
	if state in [READY, RUNUP, FLIGHT] and not played: _shuffle(dt)
	else: striker.shuffle = 0.0
	if in_hand: ball_node.position = _hand(in_hand)
	_draw_trail(); _camera(dt); _watch_speed(dt)
	ball_node.scale = Vector3.ONE * clampf(cam.global_position.distance_to(ball_node.position) / 17.0, 1.0, 3.0) if not in_hand else Vector3.ONE
	if auto != "": _auto()

func _hand(p: Player) -> Vector3:
	var x := p.sk.global_transform * p.sk.get_bone_global_pose(p.poser.id["hand_r"]); var k := p.sk.global_transform * p.sk.get_bone_global_pose(p.poser.id["middle_01_r"])
	return x.origin.lerp(k.origin, 1.12)

func _shuffle(dt: float) -> void:
	var s := hud.stick
	var rate := 1.5 if state != FLIGHT else 0.9
	var mv := Vector3(s.x, 0, s.y) * map_flip() * rate * dt
	striker.position.x = clampf(striker.position.x + mv.x, -0.30, 1.05)
	striker.position.z = clampf(striker.position.z + mv.z, -9.35, -7.7)
	striker.shuffle = move_toward(striker.shuffle, minf(1.0, s.length() * 1.4), dt * 8.0)

func _run_up(dt: float) -> void:
	if not leapt:
		var v := minf(5.4, 1.6 + t * 3.6); run_d -= v * dt
		if v > 4.4: bowler.run_clip("Sprint", v / 6.0, 0.25)
		else: bowler.run_clip("Jog", v / 3.4, 0.25)
		if run_d <= 3.05:
			leapt = true; bowler.perform(Moves.bowl, 0.0, 1.0, 0.14); bowler._from["hip"] += Vector3(0, 0, -run_d); run_d = 0.0
		bowler.position = RELEASE_ROOT + Vector3(0, 0, run_d)
	else:
		if bowler.key_t > Moves.REL - 0.40 and not lifted: lifted = true; striker.perform(Moves.backlift, 0.0, 1.0, 0.12)
		if bowler.key_t > Moves.REL - 0.30:
			Engine.time_scale = PACE[opts["pace"]][0]
			var b: Vector3 = path["pts"][path["bounce_i"]]; ring.visible = true; ring.position = Vector3(b.x, 0.03, b.z)
		if bowler.key_t >= Moves.REL:
			ft = bowler.key_t - Moves.REL; in_hand = null; state = FLIGHT; t = 0.0; trail_pts.clear()
			hud.show_chip("%s  %d km/h" % [plan["kind"].capitalize(), int(plan["kph"])], 2.6)

func _flight(dt: float) -> void:
	ft += dt
	ball_node.position = Ball.at(path, ft); ball_node.rotate_object_local(Vector3.RIGHT, -dt * 40.0)
	var tb: float = path["bounce_i"] * Ball.STEP
	if ft >= tb and not bounced: bounced = true; ring.visible = false; sfx.hit("bounce", -7.0, randf_range(0.95, 1.05))
	if played and stroke["contact"] != "none":
		if ft >= stroke["tc"]: _contact()
		return
	if miss.is_empty() and Ball.time_at_z(path, striker.position.z + 0.3) <= ft: miss = Rules.beaten(path, striker.position.x, striker.position.z, played)
	if not miss.is_empty() and ft >= miss["t"]: _missed()

func _on_swipe(dir: Vector2, tap: bool) -> void:
	if state != FLIGHT or played or ft < 0.05: return
	played = true; hud.hint = ""
	var g := Vector3(dir.x, 0, dir.y) * map_flip()              # screen up is away from the camera
	var angle := rad_to_deg(atan2(-g.x, g.z)) if not tap else 0.0
	var probe := Ball.at(path, maxf(ft, Ball.time_at_z(path, striker.position.z + 0.45)))
	var wide := striker.position.x - probe.x
	var kind := Rules.pick_stroke(angle, probe.y, wide, hud.loft, tap)
	var tc := Ball.time_at_z(path, striker.position.z + Rules.STROKES[kind][0]); var c := Ball.at(path, tc)
	var err := ft + Rules.LEAD - tc; var win: float = PACE[opts["pace"]][2]
	stroke = Rules.strike(kind, angle, err, striker.position.x - c.x, c.y, hud.loft and not tap, rng, win)
	stroke["tc"] = tc; stroke["kind"] = kind; stroke["angle"] = angle
	var tswing := maxf(tc - ft, 0.05) if stroke["contact"] != "none" else Rules.LEAD
	var at_ball := c if stroke["contact"] != "none" else Vector3(striker.position.x - clampf(striker.position.x - c.x, Rules.STROKES[kind][1], Rules.STROKES[kind][2]), clampf(c.y, 0.25, 1.3), c.z)
	var loc := Vector3(at_ball.z - striker.position.z, clampf(at_ball.y, 0.10, 1.75), striker.position.x - at_ball.x)
	if stroke["contact"] == "edge": loc.z += 0.055                  # bat just outside the line
	striker.perform(Moves.shot(kind, loc, tswing, clampf(angle, -120, 130), hud.loft and not tap), 0.0, 1.0, 0.07)
	hud.show_timing(stroke["word"] if stroke["suit"] > 0.35 or stroke["contact"] == "none" and absf(err) > win else "OUT OF REACH" if stroke["contact"] == "none" else "REACHING", err / win)
	sfx.hit("swish", -12.0)

const NAMES := {"drive": ["Straight drive", "Cover drive", "On drive"], "loft": ["Down the ground", "Over cover", "Over mid-on"], "cut": ["Cut", "Cut", "Cut"], "pull": ["Pull", "Pull", "Pull"], "flick": ["Flick", "Flick", "Flick off the pads"], "defend": ["Defended", "Defended", "Defended"]}

func _contact() -> void:
	state = HIT; t = 0.0; ht = 0.0; Engine.time_scale = 1.0
	hit_path = Ball.hit(ball_node.position, stroke["vel"])
	var homes := {}
	for n in fielders: homes[n] = Vector2(fielders[n].position.x, fielders[n].position.z)
	homes["bowler"] = Vector2(RELEASE_ROOT.x, RELEASE_ROOT.z - 1.8)
	fate = Rules.field(hit_path, homes, rng)
	hit_dir = Vector3(stroke["vel"].x, 0, stroke["vel"].z).normalized()
	match stroke["contact"]:
		"middle": sfx.hit("bat_sweet", 0.0, randf_range(0.97, 1.04)); shake = 0.05
		"ok", "soft": sfx.hit("bat_ok", -5.0 if stroke["contact"] == "ok" else -12.0)
		"edge": sfx.hit("edge", -3.0)
	if stroke["contact"] != "edge":
		var a: float = stroke["angle"]; hud.show_chip(NAMES[stroke["kind"]][0 if absf(a) < 22 else (1 if a > 0 else 2)])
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
	if w in ["four", "six"]:
		if w == "six" and ht > 0.8: ground.excite(1.0)
		if ht >= fate["t"] + (0.05 if w == "four" else -0.2) and not has_meta("roared"):
			set_meta("roared", true); ground.excite(1.0); sfx.hit("roar", -2.0 if w == "six" else -5.0); sfx.hit("clap", -8.0)
			hud.shout("SIX!" if w == "six" else "FOUR!", _comment(w), Hud.GOLD, 2.6)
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
			hud.shout("CAUGHT!", "Taken at %s" % _place_name(fate["by"]), Hud.CORAL, 2.4); striker.roams = false; partner.roams = false
		else:
			if w == "drop": hud.shout("DROPPED!", "A life for the batter", Hud.GOLD, 1.8); sfx.hit("ooh", -5.0); ground.excite(0.4)
			in_hand = p; p.perform(Moves.fielder_pick, 0.0, 1.0, 0.10)
	if settled and w != "catch":
		var since: float = ht - fate["t"]
		if in_hand and since > 0.42 and fate["by"] != "keeper":
			throw_from = _hand(in_hand); in_hand = null; throw_t = 0.0; throw_len = maxf(0.35, throw_from.distance_to(Vector3(0, 1, -10.5)) / 27.0)
		if throw_t >= 0.0: _carry(dt)
		var arrived := since > (0.42 + throw_len if throw_t >= 0.0 else 0.8)
		if arrived and _all_home(): _score_ball(fate["runs"], "run")
	elif settled and ht > fate["t"] + 0.9: _score_ball(0, "W")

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
	Engine.time_scale = 1.0; var w: String = miss["what"]; state = DEAD; t = 0.0
	match w:
		"bowled":
			ground.break_wicket("bat", Vector3(0, 0, -9), miss["at"].x); sfx.hit("stumps", 0.0); sfx.hit("ooh", -4.0); ball_node.position = miss["at"]
			hud.shout("BOWLED!", "Through the gate" if played else "Left it, and lost the stumps", Hud.CORAL, 2.2); _out(); ground.excite(0.35)
		"lbw":
			sfx.hit("pad", -2.0); sfx.hit("ooh", -5.0); hud.shout("OUT, LBW", "Dead in front", Hud.CORAL, 2.2); _out()
		"pad": sfx.hit("pad", -4.0); hud.show_chip("Off the pads"); _log(0, "0")
		"wide": extras += 1; runs += 1; log.append("wd"); hud.shout("WIDE", "One extra run, and the ball again", Hud.CREAM, 1.6); (fielders["keeper"] as Player).perform(Moves.keeper_take, 0.05, 1.0, 0.06); in_hand = fielders["keeper"]
		_:
			(fielders["keeper"] as Player).perform(Moves.keeper_take, 0.05, 1.0, 0.06); in_hand = fielders["keeper"]; sfx.hit("pad", -12.0, 1.2)
			hud.show_chip("Beaten!" if played else "Left alone"); _log(0, "0")
	if w in ["bowled", "lbw", "pad"]: throw_from = ball_node.position; miss["drop"] = true; ball_node.position.y = maxf(ball_node.position.y, Ball.R)

func _out() -> void:
	wickets += 1; _log(0, "W"); cut = "out"; cut_t = -0.9
	bowler.perform(Moves.cheer, 0.0, 1.0, 0.25); umpire.perform(Moves.umpire_out, 0.0, 1.0, 0.2)

func _log(r: int, s: String) -> void: runs += r; balls += 1; log.append(s)

func _score_ball(r: int, w: String) -> void:
	if has_meta("roared"): remove_meta("roared")
	state = DEAD; t = 0.0; settled = true
	match w:
		"six": _log(6, "6"); save["sixes"] += 1; umpire.perform(Moves.umpire_six, 0, 1, 0.2); cut = "umpire"; cut_t = 0.0
		"four": _log(4, "4"); umpire.perform(Moves.umpire_four, 0, 1, 0.2); cut = "umpire"; cut_t = 0.0
		"W":
			wickets += 1; _log(0, "W"); cut = "catch"; cut_t = 0.0; bowler.roams = false; bowler.perform(Moves.cheer, 0, 1, 0.2)
		_: _log(r, str(r)); if r > 0: sfx.hit("clap", -14.0)

func _finish_ball() -> void:
	if runs >= target or balls >= 6 or wickets >= 2: _end()
	else: _next_ball()

func _end() -> void:
	state = OVER; t = 0.0; var won := runs >= target; var tie := runs == target - 1
	save["played"] += 1
	if won: save["won"] += 1; save["streak"] += 1; save["best_streak"] = maxi(save["best_streak"], save["streak"]); ground.excite(1.6); sfx.hit("roar", -2.0)
	else: save["streak"] = 0
	_save(); _reset_field(); ball_node.visible = false; ring.visible = false
	striker.perform(Moves.bat_raise if won else Moves.dejected, 0.0, 0.8, 0.0); striker.rotation.y = -PI / 2 + (0.0)
	var line := "%d/%d chasing %d" % [runs, wickets, target]
	hud.show_result(won, tie, line, "Won %d of %d     Streak %d     Best streak %d     Sixes %d" % [save["won"], save["played"], save["streak"], save["best_streak"], save["sixes"]])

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
		w = w * w * (3.0 - 2.0 * w); p = p.lerp(Vector3(-1.6, 6.3, 31.0), w); a = a.lerp(Vector3(-0.2, 1.0, 0.0), w); f = lerpf(f, 21.0, w)
	if opts["cam"] == 1: p = Vector3(-0.30, 2.95, -16.0); a = Vector3(0.05, 0.25, 0.0); f = 33.0
	match state:
		MENU: var w := t * 0.05 + 0.6; p = Vector3(sin(w) * 9.0 + 2.0, 2.4, cos(w) * 7.0 - 4.0); a = Vector3(-2.6 * cos(w), 1.5, -9.0 + 2.6 * sin(w)); f = 50.0; snap = true
		OVER: var w := t * 0.12; p = GUARD + Vector3(-3.6 * cos(w - 0.25), 1.35, 3.0 + 1.2 * sin(w)); a = GUARD + Vector3(-0.2, 1.25, -1.25); f = 40.0; snap = true
		HIT, DEAD:
			if cut != "":
				if state == DEAD: cut_t += dt
				if cut_t >= 0.0:
					match cut:
						"umpire": p = umpire.position + Vector3(-1.3, 1.75, -4.6); a = umpire.position + Vector3(0, 1.75, 0); f = 38.0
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

# ------------------------------------------------------------------ keeping it smooth on slower phones
var _slow := 0.0; var _frames := 0; var _grade := 0
func _set_grade(g: int) -> void:
	_grade = g; var tall := float(DisplayServer.window_get_size().y)
	get_viewport().scaling_3d_scale = clampf([1000.0, 760.0, 600.0, 600.0][g] / maxf(tall, 1.0), 0.45, 1.0)
	ground.sun.directional_shadow_max_distance = [95.0, 70.0, 45.0, 45.0][g]; ground.sun.shadow_enabled = g < 3
	ground.crowd.visible_instance_count = int(ground.crowd.instance_count * [1.0, 0.8, 0.6, 0.45][g])
func _watch_speed(dt: float) -> void:
	if auto != "": return
	_slow += dt / Engine.time_scale; _frames += 1
	if _slow >= 3.0:
		if _frames / _slow < 42.0 and _grade < 3 and Time.get_ticks_msec() > 6000: _set_grade(_grade + 1)
		_slow = 0.0; _frames = 0

func _notification(what: int) -> void:
	if what == NOTIFICATION_WM_GO_BACK_REQUEST:
		if state == MENU: get_tree().quit()
		else: to_menu()

# ------------------------------------------------------------------ test pilot: --auto=<folder> plays by itself and saves pictures
func _auto_x() -> float: return clampf(Ball.at(path, Ball.time_at_z(path, GUARD.z + 0.5)).x + [0.42, 0.95, 0.35, 0.10, 0.5, 0.42][balls % 6], -0.3, 1.05)
var _shots := {}
func _touch(i: int, p: Vector2, down: bool) -> void:
	var e := InputEventScreenTouch.new(); e.index = i; e.position = get_viewport().get_screen_transform() * p; e.pressed = down; Input.parse_input_event(e)
func _drag(i: int, p: Vector2) -> void:
	var e := InputEventScreenDrag.new(); e.index = i; e.position = get_viewport().get_screen_transform() * p; Input.parse_input_event(e)
func _snap(n: String) -> void:
	if _shots.has(n) or DisplayServer.get_name() == "headless": return
	_shots[n] = true; RenderingServer.render_loop_enabled = true          # draw only the frames that are kept
	await RenderingServer.frame_post_draw
	get_viewport().get_texture().get_image().save_jpg("%s/%s.jpg" % [auto, n], 0.9); RenderingServer.render_loop_enabled = false
func _auto() -> void:
	if state == MENU:
		if t > 0.5: _snap("00_menu")
		if t > 0.7: _on_play()
	elif state == OVER:
		if t > 1.2: _snap("99_result")
		if t > 1.5: print("DRAWS ", RenderingServer.get_rendering_info(RenderingServer.RENDERING_INFO_TOTAL_DRAW_CALLS_IN_FRAME), " TRIS ", RenderingServer.get_rendering_info(RenderingServer.RENDERING_INFO_TOTAL_PRIMITIVES_IN_FRAME)); print("AUTO ", runs, "/", wickets, " target ", target, " ", log); get_tree().quit()
	else:
		var b := "%d_" % (log.size() + (0 if state != DEAD else -1))
		if state != FLIGHT and has_meta("swiping"): remove_meta("swiping")
		if wants_touch():                                             # the left thumb steers into line
			var push := clampf((_auto_x() - striker.position.x) * 6.0, -1, 1) * map_flip()
			if not has_meta("thumb"): set_meta("thumb", true); _touch(1, hud.stick_home(), true)
			_drag(1, hud.stick_home() + Vector2(push * 78.0, 0))
		elif has_meta("thumb"): remove_meta("thumb"); _touch(1, hud.stick_home(), false)
		if state == READY and t > 1.0: _snap(b + "a_ready")
		if state == RUNUP and run_d < 8 and run_d > 0: _snap(b + "b_run")
		if state == RUNUP and leapt and bowler.key_t > 0.42: _snap(b + "c_leap")
		if state == FLIGHT and ft > 0.02: _snap(b + "d_release")
		if state == FLIGHT and ft > 0.33: _snap(b + "e_flight")
		if state == FLIGHT and not played and (balls != 4 or sloppy > 0.0):
			if ft < 0.05: return
			var ang: float = [15.0, 85.0, -80.0, -50.0, 0.0, 0.0][balls % 6]; var up: bool = balls in [2, 5]
			if hud.loft != up:
				if not has_meta("tapped"): set_meta("tapped", true); _touch(5, hud.loft_home(), true); _touch(5, hud.loft_home(), false)
				return
			if has_meta("tapped"): remove_meta("tapped")
			var g := Rules.heading(ang) * map_flip(); var pr := Ball.at(path, Ball.time_at_z(path, striker.position.z + 0.45))
			var k := Rules.pick_stroke(ang, pr.y, striker.position.x - pr.x, hud.loft, false)
			if ft + Rules.LEAD >= Ball.time_at_z(path, striker.position.z + Rules.STROKES[k][0]) - 0.004 + auto_err: 
				if not has_meta("swiping"):
					set_meta("swiping", true); var o := hud.size * Vector2(0.66, 0.5); _touch(3, o, true); _drag(3, o + Vector2(g.x, g.z) * 30); _drag(3, o + Vector2(g.x, g.z) * 90); _touch(3, o + Vector2(g.x, g.z) * 120, false)
		if state == HIT: _snap(b + "f_contact")
		if state == HIT and ht > 0.09: _snap(b + "g_thru")
		if state == HIT and ht > 0.5: _snap(b + "h_ball")
		if state == HIT and ht > fate["t"]: _snap(b + "i_field")
		if state == HIT and ht > fate["t"] + 0.7: _snap(b + "j_after")
		if state == DEAD and t > 0.9: _snap(b + "k_dead")
