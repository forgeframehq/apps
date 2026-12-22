class_name Ball
extends RefCounted
## Ball flight, worked out ahead of time so the result is known the moment bat meets ball.
## World space: the batter is at -Z, the bowler at +Z, a right-hander's off side is -X.

const R := 0.036
const G := 9.81
const DRAG := 0.0052                 # per metre: about 10% of pace lost before the bounce
const STEP := 1.0 / 240.0

## d: from, kph, x and z of the bounce, swing (m/s^2 sideways, late), seam (m/s sideways off the pitch), hop (bounce).
## Returns {pts, step, bounce_i, speed}: one position every STEP seconds from the release until past the keeper.
static func delivery(d: Dictionary) -> Dictionary:
	var from: Vector3 = d["from"]; var v: float = d["kph"] / 3.6
	var aim := Vector3(d["x"], R, d["z"])
	var vel := Vector3.ZERO
	var tgt := aim
	for i in 12:                                             # aim, look where it lands, correct
		var flat := Vector3(tgt.x - from.x, 0, tgt.z - from.z)
		var t := flat.length() / v
		vel = flat / t; vel.y = (tgt.y - from.y) / t + 0.5 * G * t
		vel = vel.normalized() * v if i > 0 else vel
		var land := _fly(from, vel, d["swing"], null)
		tgt += (aim - land) * Vector3(1, 0, 1) * 0.9
	var pts := PackedVector3Array()
	var land := _fly(from, vel, d["swing"], pts)
	var bi := pts.size() - 1
	var out := _last_v
	out.y = -out.y * d["hop"]; out.x = out.x * 0.9 + d["seam"]; out.z *= 0.90
	var p := Vector3(land.x, R, land.z)
	while p.z > -24.0 and pts.size() < 1400:
		out -= out * out.length() * DRAG * STEP; out.y -= G * STEP
		p += out * STEP
		if p.y < R and out.y < 0.0: p.y = R; out.y = -out.y * 0.45
		pts.append(p)
	return {"pts": pts, "bounce_i": bi, "kph": d["kph"]}

static var _last_v := Vector3.ZERO
static func _fly(p: Vector3, v: Vector3, swing: float, rec) -> Vector3:
	var t := 0.0
	while p.y > R and t < 2.0:
		var late := smoothstep(0.08, 0.42, t)
		v -= v * v.length() * DRAG * STEP
		v.y -= G * STEP; v.x += swing * late * STEP
		var step := v * STEP
		if p.y + step.y < R: step *= (p.y - R) / maxf(1e-6, -step.y)      # stop exactly on the turf
		p += step; t += STEP
		if p.y <= R + 1e-5: p.y = R
		if rec != null: rec.append(p)
	_last_v = v
	return p

static func at(path: Dictionary, t: float) -> Vector3:
	var pts: PackedVector3Array = path["pts"]
	var f := clampf(t / STEP, 0.0, pts.size() - 1.001); var i := int(f)
	return pts[i].lerp(pts[i + 1], f - i)

## When the ball gets to a given z (after release), in seconds; -1 if never.
static func time_at_z(path: Dictionary, z: float) -> float:
	var pts: PackedVector3Array = path["pts"]
	for i in range(1, pts.size()):
		if pts[i].z <= z: return (i - (z - pts[i].z) / maxf(0.0001, pts[i - 1].z - pts[i].z)) * STEP
	return -1.0

const HSTEP := 1.0 / 60.0
## Flight off the bat until it stops or is well over the rope. Returns pts at 60 a second, first bounce, and where it crossed the rope.
static func hit(from: Vector3, vel: Vector3) -> Dictionary:
	var pts := PackedVector3Array([from]); var bounces := PackedInt32Array(); var rope := -1
	var p := from; var v := vel; var rolling := false
	for i in 900:
		for k in 4:
			var h := HSTEP / 4.0
			v -= v * v.length() * 0.0055 * h
			if not rolling:
				v.y -= G * h; p += v * h
				if p.y < R:
					p.y = R
					if absf(v.y) < 1.1: rolling = true; v.y = 0.0
					else:
						var grip := 1.0 - clampf(absf(v.y) * 0.022, 0.015, 0.24); v.y = -v.y * 0.46; v.x *= grip; v.z *= grip
					bounces.append(pts.size())
			else:
				var s := v.length()
				v = v.normalized() * maxf(0.0, s - (1.9 + s * 0.05) * h); p += v * h
		pts.append(p)
		if rope < 0 and not Ground.inside(p): rope = pts.size() - 1
		if rope > 0 and pts.size() > rope + 80: break
		if v.length() < 0.15 and rolling: break
	var six := rope > 0 and (bounces.is_empty() or bounces[0] > rope)
	return {"pts": pts, "bounces": bounces, "rope": rope, "six": six}

static func hit_at(path: Dictionary, t: float) -> Vector3:
	var pts: PackedVector3Array = path["pts"]
	var f := clampf(t / HSTEP, 0.0, pts.size() - 1.001); var i := int(f)
	return pts[i].lerp(pts[i + 1], f - i)
