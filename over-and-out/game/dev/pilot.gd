extends Node
## Test pilot: --auto=<folder> plays by itself with real touches and saves pictures.
## --mode=bat|bowl|full|nets|menus  --sloppy=<seconds of timing spread>  --cam=1  --pace=0..2  --you=0..3  --opp=0..3  --balls=<stop after n>  --grade=0..3 (how light the drawing is)
var m: Node
var out := ""; var mode := "bat"; var sloppy := 0.0; var err := 0.0; var stop := 99; var t := 0.0; var done := {}; var step := 0; var key := -1; var aims := {}; var drawn := {}

func _ready() -> void:
	process_priority = 10
	for a in OS.get_cmdline_user_args():
		var v := a.get_slice("=", 1)
		if a.begins_with("--auto="): out = v
		if a.begins_with("--mode="): mode = v
		if a.begins_with("--sloppy="): sloppy = float(v)
		if a.begins_with("--balls="): stop = int(v)
		if a.begins_with("--grade="): m._set_grade.call_deferred(int(v))
		for o in ["cam", "pace", "you", "opp"]:
			if a.begins_with("--%s=" % o): m.opts[o] = int(v)
	RenderingServer.render_loop_enabled = false

func touch(i: int, p: Vector2, down: bool) -> void:
	var e := InputEventScreenTouch.new(); e.index = i; e.position = get_viewport().get_screen_transform() * p; e.pressed = down; Input.parse_input_event(e)
func drag(i: int, p: Vector2) -> void:
	var e := InputEventScreenDrag.new(); e.index = i; e.position = get_viewport().get_screen_transform() * p; Input.parse_input_event(e)
func tap(p: Vector2) -> void: touch(7, p, true); touch(7, p, false)
func snap(n: String) -> void:
	if done.has(n) or DisplayServer.get_name() == "headless": return
	done[n] = true; RenderingServer.render_loop_enabled = true          # draw only the frames that are kept
	await RenderingServer.frame_post_draw
	drawn[n] = [Performance.get_monitor(Performance.RENDER_TOTAL_DRAW_CALLS_IN_FRAME), Performance.get_monitor(Performance.RENDER_TOTAL_PRIMITIVES_IN_FRAME), int(Performance.get_monitor(Performance.RENDER_TEXTURE_MEM_USED) / 1048576.0)]
	get_viewport().get_texture().get_image().save_jpg("%s/%s.jpg" % [out, n], 0.9); RenderingServer.render_loop_enabled = false

func _process(dt: float) -> void:
	t += dt
	if m.state == m.FRONT and mode == "menus": _menus(); return
	match m.state:
		m.FRONT:
			if t > 0.3: m.mode = mode; m.start()
		m.BREAK:
			if m.t > 1.0: snap("50_break")
			if m.t > 1.3: m.second_innings()
		m.OVER:
			if m.t > 1.2: snap("99_result")
			if m.t > 1.5: _finish()
		_: _play()

func _finish() -> void:
	print("DRAWN ", drawn)
	print("AUTO %s %d/%d target %d %s %s" % [mode, m.runs, m.wickets, m.target, m.log, m.first]); get_tree().quit()

func _menus() -> void:
	var s := ["title", "settings"]
	if t > 1.4: snap("0%d_%s" % [step, s[step]])
	if t > 1.7:
		step += 1; t = 0.0
		if step >= s.size(): get_tree().quit()
		else: m.front(s[step])

func _play() -> void:
	var n: int = m.log.size() + (0 if m.state != m.DEAD else -1) + (m.errs.size() if mode == "nets" else 0)
	if n >= stop: _finish(); return
	var id: int = (20 if not m.first.is_empty() else 0) + n; var b := "%02d_" % id
	if id != key and m.state == m.READY: key = id; err = clampf(randfn(0.0, sloppy), -0.2, 0.19); aims = {}
	if m.cut == "intro" and m.cut_t > 1.2: snap(b + "0_intro")
	if m.state == m.RUNUP and m.run_d < 8 and m.run_d > 0: snap(b + "b_run")
	if m.state == m.RUNUP and m.leapt and m.bowler.key_t > 0.42: snap(b + "c_leap")
	if m.state == m.FLIGHT and m.ft > 0.02: snap(b + "d_release")
	if m.state == m.FLIGHT and m.ft > 0.33: snap(b + "e_flight")
	if m.state == m.HIT: snap(b + "f_contact")
	if m.state == m.HIT and m.ht > 0.09: snap(b + "g_thru")
	if m.state == m.HIT and m.ht > 0.5: snap(b + "h_ball")
	if m.state == m.HIT and m.ht > m.fate["t"]: snap(b + "i_field")
	if m.state == m.HIT and m.ht > m.fate["t"] + 0.32: snap(b + "j_after")
	if m.state == m.DEAD and m.t > 0.9: snap(b + "k_dead")
	if m.user_bats: _bat(n, b)
	else: _bowl(n, b)

func _bat(n: int, b: String) -> void:
	if m.state == m.READY and m.t > 0.7 and m.cut == "": snap(b + "a_ready")
	var early: bool = m.state in [m.READY, m.RUNUP]
	if early and not m.path.is_empty():                           # the left thumb steers into line
		var x := clampf(Ball.at(m.path, Ball.time_at_z(m.path, m.GUARD.z + 0.5)).x + [0.42, 0.95, 0.35, 0.10, 0.5, 0.42][n % 6], -0.3, 1.05)
		var push: float = clampf((x - m.striker.position.x) * 6.0, -1, 1) * m.map_flip()
		if not has_meta("thumb"): set_meta("thumb", true); touch(1, m.hud.stick_home(), true)
		drag(1, m.hud.stick_home() + Vector2(push * 78.0, 0))
	elif has_meta("thumb") and not aims.has("aim"): remove_meta("thumb"); touch(1, m.hud.stick_home(), false)
	if m.state != m.FLIGHT or m.played or m.ft < 0.05 or (n % 6 == 4 and sloppy == 0.0): return
	var ang: float = [15.0, 85.0, -80.0, -50.0, 0.0, 0.0][n % 6]; var up: bool = n % 6 in [2, 5]
	var g: Vector3 = Rules.heading(ang) * m.map_flip(); var z: float = m.striker.position.z; var pr := Ball.at(m.path, Ball.time_at_z(m.path, z + 0.45))
	if m.ft > 0.10 and not aims.has("aim"): aims["aim"] = true; set_meta("thumb", true); touch(1, m.hud.stick_home(), true); drag(1, m.hud.stick_home() + Vector2(g.x, g.z) * 78.0)      # then it aims
	var k := Rules.pick_stroke(ang, pr.y, m.striker.position.x - pr.x, up, false); var back := Rules.best_foot(m.path["pts"][m.path["bounce_i"]].z)
	if m.ft + Rules.LEAD >= Ball.time_at_z(m.path, z + Rules.STROKES[k][1 if back else 0]) - 0.004 + err and not aims.has("shot"):
		aims["shot"] = true; var o: Vector2 = m.hud.loft_home() if up else m.hud.drive_home(); touch(3, o, true); touch(3, o, false)

func _bowl(n: int, b: String) -> void:
	var want: Vector2 = [Vector2(-0.15, -3.4), Vector2(-0.05, -8.0), Vector2(-0.2, 0.8), Vector2(-0.3, -3.2), Vector2(0.0, -8.1), Vector2(-0.12, -4.0)][n % 6]
	if m.state == m.READY and m.cut == "":
		if not aims.has("pill"):
			aims["pill"] = true; tap(m.hud.pill([1, 0, 0, 3, 4, 2][n % 6]).get_center())
			if n % 3 == 1: tap(m.hud.field_pill().get_center())
		var d: Vector2 = want - m.aim
		if not has_meta("thumb"): set_meta("thumb", true); touch(1, m.hud.stick_home(), true)
		drag(1, m.hud.stick_home() + Vector2(clampf(d.x * 8.0, -1, 1), clampf(d.y * 1.5, -1, 1)) * 78.0)
		if (absf(d.x) < 0.04 and absf(d.y) < 0.35 and m.t > 0.9) or m.t > 5.0:
			snap(b + "a_ready")
			if m.t > 1.1 and not aims.has("go"): aims["go"] = true; tap(m.hud.bowl_home())
	elif has_meta("thumb"): remove_meta("thumb"); touch(1, m.hud.stick_home(), false)
	if m.state == m.RUNUP and m.leapt and m.tap_in() <= -err * 0.5 + 0.008 and not aims.has("tap"): aims["tap"] = true; tap(m.hud.size * Vector2(0.8, 0.6))
