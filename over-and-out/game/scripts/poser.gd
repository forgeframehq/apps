class_name Poser
extends RefCounted
## Poses a cricketer from a few plain numbers (hips, chest, feet, hands or bat) using two-bone IK.
## Character space: +Z is where the player faces, +X is their left, +Y is up. Angles are degrees.

const SIDES := ["l", "r"]
## Channels of a key, in order, with the standing pose as defaults.
const CH := {
	"hip": [0.0, 0.0, 0.0], "hipr": [0.0, 0.0, 0.0],       # offset from standing; yaw, pitch (forward), roll
	"chest": [0.0, 0.0, 0.0], "head": [0.0, 0.0, 0.0],
	"lf": [0.13, 0.0, 0.0, 10.0, 0.0], "rf": [-0.13, 0.0, 0.0, -10.0, 0.0],   # foot x, height, z, yaw, heel lift
	"lh": [0.30, 0.86, 0.12], "rh": [-0.30, 0.86, 0.12],   # wrists
	"arm": [0.0, 0.0],                                      # bowling arm: circle angle, how much it takes over
	"grip": [0.0, 0.8, 0.3], "toe": [0.0, -1.0, 0.0], "face": [1.0, 0.0, 0.0],  # bat
}
static var _offs := {}
static var _size := 0

var sk: Skeleton3D
var id := {}
var rest := {}            # bone name -> Transform3D (skeleton space)
var main: Array[String] = ["pelvis", "spine_01", "spine_02", "spine_03", "neck_01", "head"]
var parent := {}
var hand_rest := {}
var palm_sign := {}
var turn := {}            # bone name -> world turn from rest, this frame
var at := {}              # bone name -> position, this frame
var bat_xf := Transform3D()
var uses_bat := false
var vee := {"l": 0.0, "r": 0.0}      # where the V of each thumb and finger lies: 0 on the spine of the bat, PI / 2 on the outside edge
var strain := 0.0          # how awkward the last pose is for the wrists and elbows; about 1 is comfortable, 5 looks wrong
var pole_l := Vector3(0.75, -0.25, -0.15)
var pole_r := Vector3(-0.55, -0.80, -0.10)
var elbow_keep := 0.25      # how strongly the elbows stay where pole_l and pole_r point; raised when the elbows come from a captured movement
var reach := 0.0            # how far a shoulder may slide forward on the ribs when its arm is at full stretch, in radians; used with captured movements
var settle := {}           # side -> [round the handle, elbow swing, slant] already chosen, so a captured movement can be evened out over time
var chose := {}            # what the last pose settled on, the same way
var knees := {}            # side -> which way the knee points, when it comes from a captured movement; otherwise it follows the foot
var _curl := {"l": -1.0, "r": -1.0}

static func layout() -> void:
	if _size > 0: return
	for k in CH:
		_offs[k] = _size
		_size += CH[k].size()

## Turns a list of [time, {channel: values}] into keys; a channel left out keeps its previous value.
static func keys(list: Array) -> Array:
	layout()
	var out := []
	var cur := PackedFloat32Array(); cur.resize(_size)
	for k in CH:
		for i in CH[k].size(): cur[_offs[k] + i] = CH[k][i]
	for e in list:
		cur = cur.duplicate()
		for k in e[1]:
			for i in e[1][k].size(): cur[_offs[k] + i] = e[1][k][i]
		out.append([float(e[0]), cur])
	return out

static func put(v: PackedFloat32Array, channel: String, values: Array) -> void:
	for i in values.size(): v[_offs[channel] + i] = values[i]

static func add(v: PackedFloat32Array, channel: String, i: int, x: float) -> void: v[_offs[channel] + i] += x

static func get3(v: PackedFloat32Array, channel: String) -> Vector3:
	var o: int = _offs[channel]
	return Vector3(v[o], v[o + 1], v[o + 2])

## Smooth curve through the keys that never overshoots, so planted feet stay planted.
static func sample(ks: Array, t: float) -> PackedFloat32Array:
	var n := ks.size()
	if t <= ks[0][0] or n == 1: return ks[0][1]
	if t >= ks[n - 1][0]: return ks[n - 1][1]
	var i := 0
	while t > ks[i + 1][0]: i += 1
	var t0: float = ks[i][0]
	var h: float = ks[i + 1][0] - t0
	var u := (t - t0) / h
	var a: PackedFloat32Array = ks[i][1]
	var b: PackedFloat32Array = ks[i + 1][1]
	var p: PackedFloat32Array = ks[i - 1][1] if i > 0 else a
	var q: PackedFloat32Array = ks[i + 2][1] if i + 2 < n else b
	var hp: float = t0 - ks[i - 1][0] if i > 0 else h
	var hq: float = ks[i + 2][0] - ks[i + 1][0] if i + 2 < n else h
	var out := PackedFloat32Array(); out.resize(a.size())
	var u2 := u * u; var u3 := u2 * u
	var h00 := 2.0 * u3 - 3.0 * u2 + 1.0; var h10 := (u3 - 2.0 * u2 + u) * h
	var h01 := 3.0 * u2 - 2.0 * u3; var h11 := (u3 - u2) * h
	for c in a.size():
		var s := (b[c] - a[c]) / h
		var sp := (a[c] - p[c]) / hp
		var sq := (q[c] - b[c]) / hq
		var m0 := 2.0 * s * sp / (s + sp) if s * sp > 0.0 else 0.0
		var m1 := 2.0 * s * sq / (s + sq) if s * sq > 0.0 else 0.0
		out[c] = h00 * a[c] + h10 * m0 + h01 * b[c] + h11 * m1
	return out

func _init(skeleton: Skeleton3D) -> void:
	layout()
	sk = skeleton
	for i in sk.get_bone_count():
		var n := sk.get_bone_name(i)
		id[n] = i; rest[n] = sk.get_bone_global_rest(i)
	for n in id:
		var p := sk.get_bone_parent(id[n])
		parent[n] = sk.get_bone_name(p) if p >= 0 else ""
	for s in SIDES:
		main.append_array(["clavicle_" + s, "upperarm_" + s, "lowerarm_" + s, "hand_" + s, "thigh_" + s, "calf_" + s, "foot_" + s, "ball_" + s])
	for s in SIDES:
		if id.has("twist_" + s): main.append("twist_" + s)
		var h := _r("hand_" + s)
		var d := (_r("middle_01_" + s) - h).normalized()
		var g := _r("index_01_" + s) - _r("pinky_01_" + s)
		g = (g - d * g.dot(d)).normalized()
		var bend := _r("middle_03_" + s) - _r("middle_01_" + s)
		bend -= d * bend.dot(d)
		var n := d.cross(g)
		palm_sign[s] = 1.0 if n.dot(bend) > 0.0 else -1.0
		hand_rest[s] = Basis(g, n * palm_sign[s], d)

func _r(n: String) -> Vector3: return rest[n].origin

static func ypr(y: float, p: float, r: float) -> Basis:
	return Basis(Vector3.UP, deg_to_rad(y)) * Basis(Vector3.RIGHT, deg_to_rad(p)) * Basis(Vector3.BACK, deg_to_rad(r))

static func _frame(d: Vector3, n: Vector3) -> Basis:
	d = d.normalized()
	n = (n - d * n.dot(d)).normalized()
	return Basis(d, n, d.cross(n))

## How a hand sits on the handle. The top hand's back faces mid-off, the bottom hand's palm faces the ball, and the handle lies
## across each palm at a slant, from the first finger to the heel of the hand, which is what lets the wrists hang naturally.
const HANDS_APART := 0.088
const PALM_DEEP := 0.024          # from the bones of the hand to the middle of the handle: flesh, glove and half a handle
const SLANT := 0.45          # how far the handle lies off square to the hand: least with the elbows bent, more as the arms straighten
var slant := {"l": SLANT, "r": SLANT}
const ROLL := {"l": 0.80, "r": 0.70}
func _palm(s: String) -> float: return _r("middle_01_" + s).distance_to(_r("hand_" + s)) - (0.030 if s == "l" else 0.032)
static func grip_basis(s: String, toe: Vector3, face: Vector3, off: Vector3, shift := 0.0, sl := SLANT) -> Basis:
	var r: float = ROLL[s] + shift; var fingers := face * cos(r) - off * sin(r); var palm := (off * cos(r) + face * sin(r)) * (-1.0 if s == "l" else 1.0)
	var d := fingers * cos(sl) + toe * sin(sl)
	return Basis(toe * cos(sl) - fingers * sin(sl), palm, d)

## Finds the arm for one hand on the bat. Two things may give: where round the handle the hand sits (a little) and which way the elbow
## points. It takes the pair that leaves the wrist closest to straight, so the wrist never bends further than a real one does.
## Returns the hand's basis, where the wrist is, and the direction of the elbow.
const TURNS := [-0.20, -0.10, 0.0, 0.10, 0.20]
const SWINGS := [-1.35, -0.9, -0.45, 0.0, 0.45, 0.9, 1.35]
const SLANTS := [0.30, 0.45, 0.60, 0.74]
var _gird := {}
## How the shoulder girdle turns on the ribs: up with a raised arm, and forward when the hands are far away.
func _girdle(s: String, up: float, far: float) -> Basis:
	var sg := 1.0 if s == "l" else -1.0
	return Basis(Vector3.UP, -sg * reach * smoothstep(0.46, 0.64, far)) * Basis(Vector3.BACK, sg * up * 0.42)
func _fit_arm(s: String, toe: Vector3, face: Vector3, off: Vector3, hold: Vector3, pole: Vector3) -> Array:
	var chest: Basis = turn["spine_03"]; var sh: Vector3 = at["spine_03"] + chest * (_r("upperarm_" + s) - _r("spine_03"))
	var up := clampf((hold - sh).normalized().y + 0.25, 0.0, 1.0)
	var girdle := _girdle(s, up, (hold - sh).length())
	if up > 0.0 or reach > 0.0:
		var cl: Vector3 = at["spine_03"] + chest * (_r("clavicle_" + s) - _r("spine_03"))
		sh = cl + chest * girdle * (_r("upperarm_" + s) - _r("clavicle_" + s))
	_gird[s] = girdle
	var l1 := _r("upperarm_" + s).distance_to(_r("lowerarm_" + s)); var l2 := _r("lowerarm_" + s).distance_to(_r("hand_" + s))
	var x := [0.0, 0.0, SLANT]      # round the handle, elbow, slant; each improved in turn
	if settle.has(s): x = settle[s]
	for go in ([] if settle.has(s) else [[1, SWINGS], [2, SLANTS], [0, TURNS], [1, [-0.25, 0.0, 0.25]], [2, [-0.12, 0.0, 0.12]], [0, [-0.05, 0.0, 0.05]]]):
		var c := []; var bi := 0; var k: int = go[0]; var from: float = x[k] if go[1].size() == 3 and go[1][1] == 0.0 else 0.0
		for i in go[1].size():
			x[k] = from + go[1][i]; c.append(_try(s, toe, face, off, hold, pole, sh, l1, l2, x)[0])
			if c[i] < c[bi]: bi = i
		x[k] = from + go[1][bi]
		if bi > 0 and bi < c.size() - 1: x[k] += (go[1][1] - go[1][0]) * _dip(c[bi - 1], c[bi], c[bi + 1])
		x[2] = clampf(x[2], SLANTS[0], SLANTS[-1]); x[0] = clampf(x[0], -0.21, 0.21)
	chose[s] = x.duplicate()
	var got := _try(s, toe, face, off, hold, pole, sh, l1, l2, x); strain += got[0]; slant[s] = x[2]; vee[s] = ROLL[s] + x[0]
	return got.slice(1)
static func _dip(a: float, b: float, c: float) -> float:
	var d := a - 2.0 * b + c
	return clampf(0.5 * (a - c) / d, -0.5, 0.5) if d > 0.0001 else 0.0
func _try(s: String, toe: Vector3, face: Vector3, off: Vector3, hold: Vector3, pole: Vector3, sh: Vector3, l1: float, l2: float, x: Array) -> Array:
	var shift: float = x[0]; var swing: float = x[1]; var h := grip_basis(s, toe, face, off, shift, x[2]); var w := hold - h.z * _palm(s) - h.y * PALM_DEEP
	var u := w - sh; var far := maxf(0.0, u.length() - (l1 + l2) * 0.985); var short := u.normalized() * far; var d := clampf(u.length(), 0.05, (l1 + l2) * 0.998); u = u.normalized()
	var side := (pole - u * pole.dot(u)).normalized().rotated(u, swing)
	var along := (l1 * l1 - l2 * l2 + d * d) / (2.0 * d); var elbow := sh + u * along + side * sqrt(maxf(0.0, l1 * l1 - along * along))
	var f := h.transposed() * (w - elbow).normalized()                       # the forearm as the hand sees it
	var flex := atan2(f.y, f.z); var tilt := atan2(f.x, Vector2(f.y, f.z).length())
	var e: Vector3 = turn["spine_03"].transposed() * (elbow - (at["spine_03"] as Vector3)); var out := e.x if s == "l" else -e.x
	var inside := maxf(0.0, 0.27 - out) * (1.0 - smoothstep(0.10, 0.24, e.z)) + maxf(0.0, (-0.12 if s == "l" else -0.24) - e.z) + (maxf(0.0, 0.26 - out) * (0.4 + 1.6 * (1.0 - smoothstep(0.26, 0.40, e.z))) if s == "r" else 0.0)      # not through the ribs, not far behind the back
	return [pow(flex / 0.70, 2.0) + pow((tilt - 0.20) / 0.45, 2.0) + 0.5 * shift * shift + elbow_keep * swing * swing + 60.0 * inside * inside + 2.0 * pow(x[2] - SLANT, 2.0) + 900.0 * far * far, h, w, side, short]

func _place(n: String, d: Basis) -> void:
	var p: String = parent[n]
	turn[n] = d
	at[n] = at[p] + turn[p] * (_r(n) - _r(p))

## Bends a two-bone limb so its end reaches target; pole says which way the joint points.
func _limb(up: String, low: String, end: String, target: Vector3, pole: Vector3, rest_pole: Vector3) -> void:
	var s: Vector3 = at[up]
	var l1 := _r(up).distance_to(_r(low)); var l2 := _r(low).distance_to(_r(end))
	var to := target - s
	var dist := clampf(to.length(), 0.15, (l1 + l2) * 0.9985)
	var d := to.normalized()
	pole = (pole - d * pole.dot(d)).normalized()
	var x := (l1 * l1 - l2 * l2 + dist * dist) / (2.0 * dist)
	var joint := s + d * x + pole * sqrt(maxf(0.0, l1 * l1 - x * x))
	var tip := s + d * dist
	var rd := (_r(end) - _r(up)).normalized()
	var rn := rd.cross(rest_pole); var tn := d.cross(pole)
	turn[up] = _frame(joint - s, tn) * _frame(_r(low) - _r(up), rn).transposed()
	turn[low] = _frame(tip - joint, tn) * _frame(_r(end) - _r(low), rn).transposed()
	at[low] = joint; at[end] = tip

func solve(v: PackedFloat32Array) -> void:
	var o := _offs
	var hipr: int = o["hipr"]; var ch: int = o["chest"]; var hd: int = o["head"]
	at["pelvis"] = _r("pelvis") + get3(v, "hip")
	var qh := ypr(v[hipr], v[hipr + 1], v[hipr + 2]).get_rotation_quaternion()
	var qc := ypr(v[ch], v[ch + 1], v[ch + 2]).get_rotation_quaternion()
	var qd := ypr(v[hd], v[hd + 1], v[hd + 2]).get_rotation_quaternion()
	turn["pelvis"] = Basis(qh)
	_place("spine_01", Basis(qh.slerp(qc, 0.30)))
	_place("spine_02", Basis(qh.slerp(qc, 0.65)))
	_place("spine_03", Basis(qc))
	_place("neck_01", Basis(qc.slerp(qd, 0.45)))
	_place("head", Basis(qd))
	for s in SIDES:                                         # legs
		var f: int = o[s + "f"]
		_place("thigh_" + s, turn["pelvis"])
		var yaw := v[f + 3]; var lift := v[f + 4]
		var ankle := Vector3(v[f], _r("foot_" + s).y + v[f + 1], v[f + 2])
		var flat := ypr(yaw, 0, 0)
		if lift > 0.0:                                      # heel up: turn about the ball of the foot
			var ball := flat * (_r("ball_" + s) - _r("foot_" + s))
			ankle += ball - flat * Basis(Vector3.RIGHT, deg_to_rad(lift)) * (_r("ball_" + s) - _r("foot_" + s))
		var knee: Vector3 = (flat * Vector3(0.0, 0.0, 1.0)) * 0.8 + turn["pelvis"] * Vector3(0.0, 0.1, 0.5)
		if knees.has(s): knee = knees[s]
		_limb("thigh_" + s, "calf_" + s, "foot_" + s, ankle, knee, Vector3.BACK)
		turn["foot_" + s] = flat * Basis(Vector3.RIGHT, deg_to_rad(lift))
		_place("ball_" + s, flat if lift > 0.0 else turn["foot_" + s])
	var wrist := {"l": get3(v, "lh"), "r": get3(v, "rh")}
	var grip_turn := {}; var elbow := {}; strain = 0.0
	if uses_bat:
		var toe := get3(v, "toe").normalized()
		var face := get3(v, "face"); face = (face - toe * face.dot(toe)).normalized()
		var g := get3(v, "grip"); var off := toe.cross(face)      # off: towards the outside edge
		for again in 3:                                       # both hands stay on the handle: if the arms cannot reach it, the bat comes to them
			var pull := Vector3.ZERO; strain = 0.0
			for s in SIDES:
				var fit := _fit_arm(s, toe, face, off, g + toe * (0.0 if s == "l" else HANDS_APART), pole_l if s == "l" else pole_r)
				grip_turn[s] = fit[0] * hand_rest[s].transposed(); wrist[s] = fit[1]; elbow[s] = fit[2]
				if fit[3].length_squared() > pull.length_squared(): pull = fit[3]
			if pull.length() < 0.003: break
			g -= pull * 1.05
		bat_xf = Transform3D(Basis((-toe).cross(face), -toe, face), g)
	for s in SIDES:                                         # arms
		_place("clavicle_" + s, turn["spine_03"])
		_place("upperarm_" + s, turn["spine_03"])
		var target: Vector3 = wrist[s]
		var pole: Vector3 = pole_l if s == "l" else pole_r
		if uses_bat: pole = elbow[s]
		var ang := v[o["arm"]]; var take := v[o["arm"] + 1]
		if s == "r" and take > 0.0:
			var a := deg_to_rad(ang)
			var reach: Vector3 = at["upperarm_r"] + Vector3(-0.10 - 0.05 * sin(a), -cos(a), -sin(a)).normalized() * 0.62
			target = target.lerp(reach, take)
			pole = pole.lerp(Vector3(-0.4, sin(a) * 0.4, -cos(a)) , take)
		var want := (target - (at["upperarm_" + s] as Vector3)).normalized()      # shoulder rises with a raised arm
		var up := clampf(want.y + 0.25, 0.0, 1.0)
		if up > 0.0 or (uses_bat and reach > 0.0):
			turn["clavicle_" + s] = turn["spine_03"] * (_gird[s] if uses_bat and reach > 0.0 else _girdle(s, up, 0.0))
			_place("upperarm_" + s, turn["spine_03"])
		var line := (_r("hand_" + s) - _r("upperarm_" + s)).normalized()
		var bend := _r("lowerarm_" + s) - _r("upperarm_" + s)
		bend -= line * bend.dot(line)
		_limb("upperarm_" + s, "lowerarm_" + s, "hand_" + s, target, pole, bend.normalized())
		if uses_bat:
			turn["hand_" + s] = grip_turn[s]
			var fore := (at["hand_" + s] - at["lowerarm_" + s] as Vector3).normalized()      # share the wrist twist with the forearm
			var rel: Quaternion = (grip_turn[s] * (turn["lowerarm_" + s] as Basis).transposed()).get_rotation_quaternion()
			var tw := 2.0 * atan2(Vector3(rel.x, rel.y, rel.z).dot(fore), rel.w)
			turn["lowerarm_" + s] = Basis(fore, wrapf(tw, -PI, PI) * 0.18) * turn["lowerarm_" + s]
			if id.has("twist_" + s): turn["twist_" + s] = Basis(fore, wrapf(tw, -PI, PI) * 0.55) * turn["lowerarm_" + s]
		else:
			turn["hand_" + s] = turn["lowerarm_" + s]
			if id.has("twist_" + s): turn["twist_" + s] = turn["lowerarm_" + s]

## Writes the solved pose to the skeleton; mix < 1 blends from what is there (a clip or a snapshot).
func apply(mix := 1.0, from: Dictionary = {}) -> void:
	if uses_bat:
		for s in SIDES: hold_handle(s)
	for n in main:
		var p: String = parent[n]
		var g: Basis = turn[n] * rest[n].basis
		var loc: Basis = ((turn[p] * rest[p].basis).transposed() * g) if p != "" else g
		var q := loc.get_rotation_quaternion()
		if mix < 1.0 and from.has(n): q = (from[n] as Quaternion).slerp(q, mix)
		sk.set_bone_pose_rotation(id[n], q)
	var hip: Vector3 = at["pelvis"]
	if mix < 1.0 and from.has("hip"): hip = (from["hip"] as Vector3).lerp(hip, mix)
	sk.set_bone_pose_position(id["pelvis"], hip)

## Running with the bat in the right hand: the arm hangs a little straighter than a sprinter's and the blade points ahead of the runner.
## Call it after a clip has posed the skeleton. Clips run towards +Z.
func carry_bat() -> void:
	var low := sk.get_bone_global_pose(id["lowerarm_r"]); var hand := sk.get_bone_global_pose(id["hand_r"])
	var fore := (hand.origin - low.origin).normalized(); var want := (fore * 0.55 + Vector3(-0.06, -0.62, 0.22)).normalized()
	low.basis = Basis(Quaternion(fore, want)) * low.basis; sk.set_bone_global_pose(id["lowerarm_r"], low)
	var toe := (Vector3(0.10, 0.0, 1.0) + want * 0.30).normalized()
	var palm := Vector3.RIGHT; palm = (palm - toe * palm.dot(toe)).normalized(); var fingers := palm.cross(toe)      # fingers point down, palm in towards the thigh
	var r: float = ROLL["r"]; var face := fingers * cos(r) + palm * sin(r); var off := toe.cross(face)
	var h := grip_basis("r", toe, face, off)
	hand = sk.get_bone_global_pose(id["hand_r"]); hand.basis = h * hand_rest["r"].transposed() * rest["hand_r"].basis; sk.set_bone_global_pose(id["hand_r"], hand)

func snapshot() -> Dictionary:
	var d := {}
	for n in main: d[n] = sk.get_bone_pose_rotation(id[n])
	d["hip"] = sk.get_bone_pose_position(id["pelvis"])
	return d

## Wraps the fingers and thumb of one hand round the bat handle: every joint is laid on a circle about the handle, one bone after another.
var _laid := {"l": -1.0, "r": -1.0}
func hold_handle(s: String) -> void:
	if absf(_laid[s] - slant[s]) < 0.03 and _curl[s] == 1.0: return
	_curl[s] = 1.0; _laid[s] = slant[s]; var sl: float = slant[s]
	var h: Basis = hand_rest[s]; var at0 := _r("hand_" + s); var inv := h.transposed()
	var axis := Vector3(cos(sl), 0, sin(sl)); var away := Vector3(-sin(sl), 0, cos(sl)); var mid := Vector3(0, PALM_DEEP, _palm(s))
	for f in ["index", "middle", "ring", "pinky", "thumb"]:
		var way := -1.0 if f == "thumb" else 1.0; var ring := 0.0300 if f == "thumb" else 0.0265
		var p3: Vector3 = inv * (_r("%s_01_%s" % [f, s]) - at0); var held := Basis.IDENTITY
		for k in 3:
			var n: String = "%s_0%d_%s" % [f, k + 1, s]; var next := _r("%s_0%d_%s" % [f, k + 2, s]) if k < 2 else _r(n) + (_r(n) - _r("%s_0%d_%s" % [f, k, s])) * 0.85
			var bone: Vector3 = inv * (next - _r(n)); var l := bone.length(); var rel := p3 - mid
			var p := Vector2(rel.dot(away) * way, rel.y)          # seen along the handle; wrapping goes from the palm (y below), out along x, to y above
			var go := _wrap(p, l * (0.97 if f == "thumb" else 1.0), ring) - p
			var along := axis * (l * 0.22 if f == "thumb" else 0.0)
			if f == "thumb" and k == 0: go = Vector2(0.10, 0.85) * l; along = axis * l * 0.50      # the ball of the thumb only leans over
			var want := (away * go.x * way + Vector3(0, go.y, 0) + along).normalized()
			var d := Basis(Quaternion((h * bone).normalized(), (h * want).normalized()))
			var loc: Basis = (held * rest[parent[n]].basis).transposed() * (d * rest[n].basis)
			sk.set_bone_pose_rotation(id[n], loc.get_rotation_quaternion()); held = d; p3 += want * l

## From p, the point one bone length on that lies on the ring, on the side the wrap is going; if the ring is out of reach, straight along its edge.
static func _wrap(p: Vector2, l: float, r: float) -> Vector2:
	var D := p.length()
	if D < r + l and D > absf(r - l) and D > 0.001:
		var a := (r * r - l * l + D * D) / (2.0 * D); var b := sqrt(maxf(0.0, r * r - a * a)); var u := p / D; var v := Vector2(-u.y, u.x)
		return u * a + v * b
	if D >= r + l: var u := -p / D; var t := asin(clampf(r / D, 0.0, 1.0)); return p + u.rotated(-t) * l
	return p + Vector2(-p.y, p.x).normalized() * l

## Closes the fingers: 0 open, 1 fist.
func curl(s: String, amount: float) -> void:
	if is_equal_approx(_curl[s], amount): return
	_curl[s] = amount
	var axis: Vector3 = hand_rest[s].x * -palm_sign[s]
	var prev := {}
	for f in ["index", "middle", "ring", "pinky", "thumb"]:
		var sum := 0.0
		for k in 3:
			var n: String = "%s_0%d_%s" % [f, k + 1, s]
			sum += amount * ([0.95, 1.35, 0.9][k] if f != "thumb" else [0.25, 0.45, 0.5][k])
			var ax: Vector3 = axis if f != "thumb" else (axis * 0.3 + (hand_rest[s].z as Vector3) * palm_sign[s]).normalized()
			var d := Basis(ax, sum)
			prev[n] = d
			var p: String = parent[n]
			var dp: Basis = prev.get(p, Basis.IDENTITY)
			var loc: Basis = (dp * rest[p].basis).transposed() * (d * rest[n].basis)
			sk.set_bone_pose_rotation(id[n], loc.get_rotation_quaternion())
