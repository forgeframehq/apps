extends SceneTree
# Looks for nearby hand and bat positions that are easier on the wrists, and prints them. -- all | name[,name]
var p: Poser; var rng := RandomNumberGenerator.new(); const O := ["grip", "toe", "face"]
func cost(v: PackedFloat32Array, base: PackedFloat32Array, hit: bool) -> float:
	p.solve(v); var t := p.get3(v, "toe").normalized(); var t0 := p.get3(base, "toe").normalized(); var f := p.get3(v, "face").normalized(); var f0 := p.get3(base, "face").normalized()
	return p.strain + 14.0 * (p.get3(v, "grip") - p.get3(base, "grip")).length_squared() * (0.0 if hit else 1.0) + (1.2 if not hit else 3.0) * pow(t.angle_to(t0), 2.0) + (0.25 if not hit else 40.0) * pow(f.angle_to(f0), 2.0)
var last := Quaternion.IDENTITY; var lift := Quaternion.IDENTITY
func square(v: PackedFloat32Array) -> void:
	var t := p.get3(v, "toe").normalized(); var f := p.get3(v, "face"); set3(v, "toe", t); set3(v, "face", (f - t * f.dot(t)).normalized())
func set3(v: PackedFloat32Array, k: String, x: Vector3) -> void:
	Poser.put(v, k, [x.x, x.y, x.z])
func _initialize():
	Moves.setup(); rng.seed = 7; var body := Cricketer.build({}, "far"); root.add_child(body); p = Poser.new(body.find_children("*", "Skeleton3D", true, false)[0]); p.uses_bat = true
	var bz := {"drive": Vector3(.72, .32, .42), "loft": Vector3(.66, .36, .36), "pull": Vector3(.5, 1.1, .5), "cut": Vector3(.2, .8, .9), "flick": Vector3(.6, .4, .1)}; var ways := {"pull": -80.0, "cut": 85.0, "flick": -50.0}
	var jobs := {"tap": [Moves.stance_tap, 0.0], "tap up": [Moves.stance_tap, 0.44], "ready": [Moves.stance, 0.0], "lift": [Moves.backlift, 0.42]}
	for k in bz:
		for t in [0.187, 0.34, 0.45, 0.66]: jobs["%s %.2f" % [k, t]] = [Moves.shot(k, bz[k], 0.34, ways.get(k, 0.0), k == "loft"), t]
	for k in ["drive", "flick"]:
		for t in [0.187, 0.34, 0.46, 0.68]: jobs["back %s %.2f" % [k, t]] = [Moves.shot(k, Vector3(.0, .9, .35), 0.34, 15.0 if k == "drive" else -50.0, false, true), t]
	var only := OS.get_cmdline_user_args()
	for k in jobs:
		if only.size() > 0 and only[0] != "all" and not (k in only[0].split(",")): continue
		var base := Poser.sample(jobs[k][0], jobs[k][1]); var hit: bool = k.ends_with("0.34"); var best := base.duplicate(); var linked: bool = " 0." in k; var turnto := func(v: PackedFloat32Array) -> float:
			var t := p.get3(v, "toe"); var f := p.get3(v, "face"); return 0.35 * pow(Quaternion(Basis((-t).cross(f), -t, f)).angle_to(last), 2.0) if linked else 0.0
		if k.ends_with("0.19"): last = lift
		square(best); var c: float = cost(best, base, hit) + turnto.call(best); var was := p.strain; var ball := p.get3(base, "grip") + p.get3(base, "toe").normalized() * Moves.SWEET
		for n in 700:
			var w := 0.30 * pow(1.0 - n / 700.0, 1.5) + 0.02; var v := best.duplicate(); var r := func() -> Vector3: return Vector3(rng.randfn(), rng.randfn(), rng.randfn()) * w
			set3(v, "toe", (p.get3(v, "toe").normalized() + r.call()).normalized()); set3(v, "face", (p.get3(v, "face").normalized() + r.call() * (1.6 if not hit else 0.3)).normalized())
			set3(v, "grip", ball - p.get3(v, "toe") * Moves.SWEET if hit else p.get3(v, "grip") + r.call() * 0.35)
			square(v); var d: float = cost(v, base, hit) + turnto.call(v)
			if d < c: c = d; best = v
		var bt := p.get3(best, "toe"); var bf := p.get3(best, "face"); last = Quaternion(Basis((-bt).cross(bf), -bt, bf))
		if k == "lift": lift = last
		cost(best, base, hit); print("%-11s %5.1f -> %4.1f  grip %s (moved %s)  toe %s  face %s" % [k, was, p.strain, p.get3(best, "grip"), p.get3(best, "grip") - p.get3(base, "grip"), p.get3(best, "toe"), p.get3(best, "face")])
	quit()
