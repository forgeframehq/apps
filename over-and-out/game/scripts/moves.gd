class_name Moves
extends RefCounted
## Hand-posed movements, written as keys for Poser. Batter: +X points at the bowler, +Z is the off side.

const SWEET := 0.60        # top hand to the middle of the bat

static var stance: Array
static var backlift: Array
static var bowl: Array
static var keeper_ready: Array
static var keeper_take: Array
static var fielder_ready: Array
static var fielder_pick: Array
static var umpire_still: Array
static var umpire_four: Array
static var umpire_six: Array
static var umpire_out: Array
static var cheer: Array
static var dejected: Array
static var bat_raise: Array
static var partner_wait: Array

const STAND := {
	"lf": [0.24, 0, 0.02, 28, 0], "rf": [-0.22, 0, 0.0, -4, 0], "hip": [0.0, -0.09, -0.03], "hipr": [14, 12, 0],
	"chest": [20, 34, 0], "head": [74, 12, 0],
	"grip": [-0.04, 0.80, 0.36], "toe": [-0.22, -0.95, 0.02], "face": [0.85, 0.0, 0.45]}
const LIFT := {
	"hip": [-0.05, -0.11, -0.02], "hipr": [6, 12, 2], "chest": [2, 28, 4], "head": [74, 14, 0],
	"grip": [-0.27, 1.02, 0.27], "toe": [-0.62, 0.72, 0.12], "face": [0.3, 0.1, 0.9]}

static func setup() -> void:
	if stance.size() > 0: return
	var tap := STAND.duplicate(true); tap["grip"] = [-0.04, 0.83, 0.36]; tap["toe"] = [-0.34, -0.93, 0.02]
	stance = Poser.keys([[0.0, STAND], [0.35, tap], [0.5, STAND], [0.9, STAND], [1.2, tap], [1.36, STAND], [2.6, STAND]])
	backlift = Poser.keys([[0.0, STAND], [0.42, LIFT], [0.8, LIFT]])
	# Right-arm fast. Time 0 is the start of the leap, REL is the release; z = 0 is where the front foot lands.
	bowl = Poser.keys([
		[0.00, {"hip": [0, -0.05, -3.05], "hipr": [0, 8, 0], "chest": [12, 12, 0], "head": [0, 5, 0], "lf": [0.09, 0.02, -2.75, 0, 0], "rf": [-0.09, 0.35, -3.45, 0, 60], "lh": [0.22, 1.10, -2.72], "rh": [-0.32, 0.98, -3.22], "arm": [0, 0]}],
		[0.16, {"hip": [0, 0.10, -2.30], "hipr": [-30, 2, 0], "chest": [-35, -6, 0], "lf": [0.10, 0.28, -2.45, -10, 55], "rf": [-0.08, 0.42, -2.05, -40, 10], "lh": [0.20, 1.62, -1.95], "rh": [-0.20, 1.30, -2.05]}],
		[0.32, {"hip": [-0.02, -0.02, -1.52], "hipr": [-62, -6, 0], "chest": [-68, -14, 0], "head": [-8, 2, 0], "lf": [0.10, 0.45, -0.95, -30, 0], "rf": [-0.04, 0.0, -1.58, -75, 0], "lh": [0.14, 1.92, -1.10], "rh": [-0.24, 1.32, -1.62], "arm": [40, 0.0]}],
		[0.44, {"hip": [0, -0.08, -0.92], "hipr": [-52, -2, 0], "chest": [-62, -8, 8], "head": [-4, 4, 0], "lf": [0.02, 0.12, -0.08, -5, 0], "rf": [-0.04, 0.0, -1.58, -70, 25], "lh": [0.12, 1.55, -0.30], "rh": [-0.35, 1.05, -1.35], "arm": [82, 1.0]}],
		[0.50, {"hip": [0, -0.07, -0.66], "hipr": [-30, 6, 0], "chest": [-34, 4, 12], "lf": [0.02, 0.0, 0.0, 0, 0], "rf": [-0.05, 0.0, -1.55, -55, 50], "lh": [0.26, 1.15, -0.30], "arm": [128, 1.0]}],
		[0.56, {"hip": [0.02, -0.05, -0.42], "hipr": [-4, 14, 0], "chest": [8, 20, 14], "head": [0, 10, 4], "rf": [-0.08, 0.10, -1.30, -30, 70], "lh": [0.26, 0.98, -0.40], "arm": [186, 1.0]}],
		[0.66, {"hip": [0.03, -0.10, -0.08], "hipr": [22, 26, 0], "chest": [42, 50, 6], "head": [4, 14, 0], "rf": [-0.14, 0.38, -0.62, -10, 60], "lh": [0.42, 1.05, -0.35], "arm": [292, 1.0]}],
		[0.80, {"hip": [0.02, -0.12, 0.30], "hipr": [24, 26, 0], "chest": [46, 54, 0], "lf": [0.02, 0.0, 0.0, 0, 45], "rf": [-0.12, 0.25, 0.35, 5, 10], "lh": [0.42, 1.20, -0.10], "rh": [0.20, 0.62, 0.62], "arm": [352, 0.35]}],
		[0.96, {"hip": [-0.02, -0.10, 0.80], "hipr": [10, 20, 0], "chest": [24, 40, 0], "head": [0, 6, 0], "lf": [0.10, 0.30, 0.35, 5, 60], "rf": [-0.14, 0.0, 0.85, 0, 0], "lh": [0.36, 1.02, 0.95], "rh": [0.02, 0.74, 1.12], "arm": [360, 0.0]}],
		[1.18, {"hip": [0, -0.07, 1.45], "hipr": [0, 14, 0], "chest": [4, 26, 0], "lf": [0.14, 0.0, 1.55, 5, 0], "rf": [-0.14, 0.02, 0.95, 0, 50], "lh": [0.34, 0.98, 1.60], "rh": [-0.24, 0.96, 1.72]}],
		[1.45, {"hip": [0, -0.12, 1.85], "hipr": [0, 16, 0], "chest": [0, 26, 0], "rf": [-0.20, 0.0, 2.0, -5, 0], "lf": [0.18, 0, 1.70, 8, 0], "lh": [0.26, 0.92, 2.22], "rh": [-0.26, 0.92, 2.24]}],
		[2.2, {"hip": [0, -0.03, 1.90], "hipr": [0, 5, 0], "chest": [0, 8, 0], "lh": [0.30, 0.90, 2.05], "rh": [-0.30, 0.90, 2.05]}],
	])
	var crouch := {"hip": [0, -0.42, -0.10], "hipr": [0, 28, 0], "chest": [0, 48, 0], "head": [0, 2, 0], "lf": [0.26, 0, 0.02, 22, 0], "rf": [-0.26, 0, 0.02, -22, 0], "lh": [0.10, 0.44, 0.50], "rh": [-0.10, 0.44, 0.50]}
	var crouch2 := crouch.duplicate(true); crouch2["hip"] = [0, -0.40, -0.10]
	keeper_ready = Poser.keys([[0.0, crouch], [0.7, crouch2], [1.4, crouch]])
	keeper_take = Poser.keys([[0.0, crouch], [0.16, {"hip": [0, -0.16, -0.02], "chest": [0, 22, 0], "lh": [0.07, 0.95, 0.52], "rh": [-0.07, 0.95, 0.52]}],
		[0.30, {"lh": [0.07, 0.98, 0.34], "rh": [-0.07, 0.98, 0.34]}], [1.0, {"hip": [0, -0.02, 0], "chest": [0, 6, 0], "hipr": [0, 0, 0]}]])
	var ready := {"hip": [0, -0.16, -0.04], "hipr": [0, 18, 0], "chest": [0, 32, 0], "head": [0, 0, 0], "lf": [0.25, 0, 0, 14, 0], "rf": [-0.25, 0, 0, -14, 0], "lh": [0.20, 0.66, 0.38], "rh": [-0.20, 0.66, 0.38]}
	fielder_ready = Poser.keys([[0.0, ready], [1.0, {"hip": [0, -0.14, -0.04]}], [2.0, ready]])
	fielder_pick = Poser.keys([[0.0, {"hip": [0, -0.45, -0.05], "hipr": [0, 40, 0], "chest": [0, 74, 0], "head": [0, 40, 0], "lf": [0.16, 0, 0.30, 10, 0], "rf": [-0.18, 0, -0.25, -20, 35], "lh": [0.12, 0.12, 0.55], "rh": [-0.06, 0.10, 0.55]}],
		[0.25, {"hip": [0, -0.12, -0.05], "hipr": [-40, 5, 0], "chest": [-60, -4, 0], "head": [0, 0, 0], "lh": [0.10, 1.45, 0.50], "rh": [-0.40, 1.55, -0.40]}],
		[0.42, {"hipr": [10, 12, 0], "chest": [35, 25, 0], "lh": [0.35, 1.0, -0.1], "rh": [-0.02, 1.35, 0.62]}],
		[0.9, {"hip": [0, 0, 0], "hipr": [0, 0, 0], "chest": [0, 4, 0], "lf": [0.14, 0, 0.1, 8, 0], "rf": [-0.14, 0, 0, -8, 0], "lh": [0.30, 0.86, 0.12], "rh": [-0.30, 0.86, 0.12]}]])
	var still := {"chest": [0, 4, 0], "lh": [0.10, 0.95, -0.22], "rh": [-0.10, 0.95, -0.22]}
	umpire_still = Poser.keys([[0.0, still], [1.0, still]])
	var sway := func(a: float) -> Dictionary: return {"lh": [0.30, 0.9, 0.05], "rh": [-0.12 - 0.42 * a, 1.18, 0.52 - 0.14 * a]}
	umpire_four = Poser.keys([[0.0, still], [0.4, sway.call(0.0)], [0.7, sway.call(1.0)], [1.0, sway.call(0.0)], [1.3, sway.call(1.0)], [1.6, sway.call(0.0)], [2.2, still]])
	umpire_six = Poser.keys([[0.0, still], [0.5, {"lh": [0.26, 2.06, 0.05], "rh": [-0.26, 2.06, 0.05], "head": [0, -6, 0]}], [2.0, {}], [2.5, still]])
	umpire_out = Poser.keys([[0.0, still], [0.45, {"rh": [-0.24, 2.04, 0.18], "lh": [0.30, 0.86, 0.05]}], [2.0, {}], [2.5, still]])
	cheer = Poser.keys([[0.0, {"hip": [0, -0.16, 0], "hipr": [0, 14, 0], "chest": [0, 18, 0], "lh": [0.35, 0.9, 0.2], "rh": [-0.35, 0.9, 0.2]}],
		[0.25, {"hip": [0, 0.30, 0], "hipr": [0, 0, 0], "chest": [0, -8, 0], "head": [0, -14, 0], "lf": [0.16, 0.30, -0.1, 10, 40], "rf": [-0.16, 0.34, -0.2, -10, 50], "lh": [0.42, 2.10, 0.1], "rh": [-0.42, 2.12, 0.1]}],
		[0.5, {"hip": [0, -0.08, 0], "lf": [0.16, 0, 0, 10, 0], "rf": [-0.16, 0, 0, -10, 0]}], [0.8, {"hip": [0, 0, 0]}], [1.1, {"lh": [0.46, 1.95, 0.1]}], [1.4, {"lh": [0.42, 2.10, 0.1]}], [2.2, {"lh": [0.40, 1.75, 0.2], "rh": [-0.40, 1.75, 0.2]}]])
	dejected = Poser.keys([[0.0, STAND], [0.6, {"hip": [0, 0, 0], "hipr": [40, 0, 0], "chest": [45, 12, 0], "head": [50, 34, 0], "grip": [0.16, 0.92, 0.28], "toe": [0.25, -0.95, 0.1], "face": [0.6, 0, 0.7]}], [3.0, {}]])
	partner_wait = Poser.keys([[0.0, {"hip": [0, -0.05, 0], "hipr": [0, 6, 0], "chest": [0, 18, 0], "head": [0, 2, 0], "lf": [0.16, 0, 0.22, 12, 0], "rf": [-0.16, 0, -0.10, -14, 0], "grip": [-0.10, 0.90, 0.26], "toe": [-0.25, -0.93, 0.28], "face": [0.2, 0.2, 1.0]}], [1.2, {"hip": [0, -0.06, 0.02]}], [2.4, {"hip": [0, -0.05, 0]}]])
	bat_raise = Poser.keys([[0.0, STAND], [0.7, {"hip": [0, 0, 0], "hipr": [40, 0, 0], "chest": [50, -4, 0], "head": [70, -8, 0], "grip": [0.30, 1.72, 0.22], "toe": [0.25, 0.95, 0.1], "face": [0.9, -0.2, 0.0]}], [2.2, {}], [3.0, STAND]])

## Hands meet the ball at loc (the fielder's own space), then come in to the chest.
static func catch_at(loc: Vector3) -> Array:
	var y := clampf(loc.y, 0.15, 2.2); var x := clampf(loc.x, -0.6, 0.6); var z := clampf(loc.z, 0.15, 0.6); var low := clampf((1.0 - y) * 0.5, 0.0, 0.42)
	return Poser.keys([[0.0, {"hip": [x * 0.3, -low, 0], "hipr": [0, low * 60, 0], "chest": [x * 20, low * 100 - 6, 0], "head": [x * 30, low * 40 - (y - 1.4) * 25, 0], "lf": [0.24, 0, 0.1, 12, 0], "rf": [-0.24, 0, -0.1, -12, 0], "lh": [x + 0.07, y - 0.06, z], "rh": [x - 0.07, y - 0.06, z]}],
		[0.25, {"hip": [0, -0.10, 0], "chest": [0, 16, 0], "head": [0, 12, 0], "lh": [0.08, 1.12, 0.26], "rh": [-0.08, 1.12, 0.26]}], [0.55, {"hip": [0, 0, 0], "hipr": [0, 0, 0], "chest": [0, 0, 0], "head": [0, -10, 0]}],
		[0.9, {"lh": [0.40, 1.70, 0.2], "rh": [-0.30, 2.10, 0.1]}], [1.3, {"rh": [-0.30, 1.90, 0.15]}], [1.7, {"rh": [-0.30, 2.10, 0.1]}], [2.6, {}]])

const REL := 0.56          # release moment within `bowl`

static func arr(v: Vector3) -> Array: return [v.x, v.y, v.z]

## Keys for a stroke: t = 0 now (bat already lifted), contact at tc with the ball at b (batter space).
## turn_deg: where the ball should go; 0 straight at the bowler, + is the off side, - is the leg side.
static func shot(kind: String, b: Vector3, tc: float, turn_deg: float, loft: bool) -> Array:
	var dir := Vector3(cos(deg_to_rad(turn_deg)), 0.35 if loft else -0.12, sin(deg_to_rad(turn_deg)))
	var up := 0.12 if loft else 0.0
	var k := {}; var mid := {}; var thru := {}; var fin := {}
	match kind:
		"drive", "loft", "defend":
			var toe := Vector3(-0.16, -0.96, 0.10) if kind != "defend" else Vector3(-0.30, -0.94, 0.06)
			if loft: toe = Vector3(0.10, -0.97, 0.14)
			toe = toe.normalized()
			var g := b - toe * SWEET - Vector3(dir.x, 0, dir.z) * 0.03
			var fz := clampf(b.z - 0.27, -0.12, 0.42)
			var fx := clampf(b.x - 0.10, 0.30, 0.72)
			k = {"lf": [fx, 0, fz, clampf(35 - turn_deg * 0.2, 10, 60), 0], "rf": [-0.24, 0, 0.0, 4, 35], "hip": [fx * 0.52, -0.17, fz * 0.55 - 0.02], "hipr": [30, 14, -6],
				"chest": [34 - turn_deg * 0.15, 34 - up * 80, -14], "head": [66, 34, 0], "grip": arr(g), "toe": arr(toe), "face": arr(dir)}
			mid = {"lf": [fx * 0.8, 0.06, fz * 0.8, 40, 0], "hip": [fx * 0.35, -0.13, fz * 0.35], "chest": [16, 30, -4], "head": [70, 26, 0], "grip": [g.x - 0.22, g.y + 0.10, g.z - 0.10], "toe": [-0.85, -0.42, 0.10], "face": [0.45, -0.6, 0.6]}
			if kind == "defend":
				thru = {"grip": arr(g + Vector3(0.03, 0.0, 0)), "toe": arr(toe)}
				fin = thru
			else:
				var f := Vector3(dir.x, 0, dir.z).normalized()
				thru = {"hip": [fx * 0.62, -0.13, fz * 0.6], "chest": [52 - turn_deg * 0.3, 16 - up * 60, -8], "head": [64 - turn_deg * 0.4, 16, 0], "rf": [-0.18, 0.0, 0.02, 20, 55], "grip": arr(g + f * 0.30 + Vector3(0, 0.26, 0)), "toe": arr((f * 0.80 + Vector3(0, -0.45, 0)).normalized()), "face": arr((f * 0.4 + Vector3(0, 0.8, 0)).normalized())}
				fin = {"chest": [64 - turn_deg * 0.35, 4 - up * 60, -4], "head": [70 - turn_deg * 0.6, 2, 0], "grip": [0.42 + f.x * 0.10, 1.52, 0.16 + f.z * 0.2], "toe": [-0.35, 0.55, -0.72] if loft else [0.25, 0.92, -0.25], "face": [-0.6, 0.3, -0.5]}
		"cut":
			var toe := Vector3(0.18, clampf((b.y - 1.05) * 0.9, -0.55, 0.1), 0.88).normalized()
			var g := b - toe * SWEET
			k = {"rf": [-0.34, 0, 0.26, -12, 0], "lf": [0.20, 0, 0.04, 15, 25], "hip": [-0.12, -0.17, 0.08], "hipr": [-8, 16, 0], "chest": [-6, 32, 2], "head": [48, 20, 0], "grip": arr(g), "toe": arr(toe), "face": arr(dir)}
			mid = {"rf": [-0.32, 0.05, 0.2, -12, 0], "hip": [-0.10, -0.12, 0.04], "chest": [-16, 24, 4], "head": [58, 18, 0], "grip": [-0.26, 1.16, 0.38], "toe": [-0.72, 0.32, 0.45], "face": [0.35, -0.55, 0.7]}
			thru = {"chest": [24, 24, 0], "head": [30, 14, 0], "grip": arr(g + Vector3(0.16, 0.10, 0.02)), "toe": [0.92, -0.05, 0.35], "face": [-0.1, 0.6, 0.8]}
			fin = {"chest": [48, 12, 0], "hip": [-0.04, -0.10, 0.04], "head": [30, 8, 0], "grip": [0.36, 1.36, 0.26], "toe": [0.35, 0.62, -0.62], "face": [-0.5, 0.5, 0.2]}
		"pull":
			var toe := Vector3(0.42, clampf((b.y - 1.12) * 0.8, -0.45, 0.2), 0.84).normalized()
			var g := b - toe * SWEET
			g.z = maxf(g.z, 0.12)
			k = {"rf": [-0.30, 0, 0.10, 14, 20], "lf": [0.16, 0, -0.16, 62, 0], "hip": [-0.10, -0.12, -0.05], "hipr": [48, 8, 0], "chest": [58, 16, 0], "head": [76, 14, 0], "grip": arr(g), "toe": arr(toe), "face": arr(dir)}
			mid = {"rf": [-0.34, 0.0, 0.12, 0, 0], "lf": [0.20, 0.08, -0.08, 40, 10], "hip": [-0.14, -0.12, 0.0], "hipr": [18, 10, 0], "chest": [14, 14, 4], "head": [76, 14, 0], "grip": [-0.22, 1.22, 0.34], "toe": [-0.55, 0.30, 0.75], "face": [0.8, -0.2, 0.6]}
			thru = {"hipr": [74, 6, 0], "chest": [98, 10, 0], "head": [98, 6, 0], "grip": [0.34, 1.30, -0.06], "toe": [0.55, 0.12, -0.82], "face": [-0.7, 0.2, -0.4], "rf": [-0.24, 0, 0.14, 34, 50]}
			fin = {"hipr": [84, 4, 0], "chest": [118, 4, 0], "head": [112, 2, 0], "grip": [0.16, 1.46, -0.24], "toe": [-0.62, 0.20, -0.72], "face": [-0.6, 0.4, 0.5]}
		_: # flick off the pads
			var toe := Vector3(-0.10, -0.97, 0.10).normalized()
			var g := b - toe * SWEET - Vector3(0.02, 0, 0)
			k = {"lf": [0.42, 0, -0.02, 48, 0], "rf": [-0.22, 0, 0.0, 4, 25], "hip": [0.20, -0.14, 0.0], "hipr": [34, 12, -4], "chest": [38, 28, -8], "head": [72, 32, 0], "grip": arr(g), "toe": arr(toe), "face": [0.9, -0.05, 0.3]}
			mid = {"lf": [0.36, 0.05, -0.02, 40, 0], "hip": [0.12, -0.12, 0.0], "chest": [18, 28, -2], "head": [74, 26, 0], "grip": [g.x - 0.18, g.y + 0.08, g.z - 0.06], "toe": [-0.82, -0.45, 0.10], "face": [0.5, -0.6, 0.5]}
			thru = {"hipr": [48, 8, -4], "chest": [62, 18, -4], "head": [92, 18, 0], "grip": [0.42, 1.02, 0.14], "toe": [0.70, -0.30, -0.50], "face": [-0.2, 0.5, -0.85]}
			fin = {"chest": [80, 8, 0], "head": [104, 6, 0], "grip": [0.36, 1.34, 0.02], "toe": [0.30, 0.62, -0.70], "face": [-0.7, 0.3, -0.3]}
	return Poser.keys([[-0.42, STAND], [0.0, LIFT], [tc * 0.55, mid], [tc, k], [tc + 0.11, thru], [tc + 0.32, fin], [tc + 1.1, fin], [tc + 1.9, STAND]])
