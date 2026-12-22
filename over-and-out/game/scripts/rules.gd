class_name Rules
extends RefCounted
## The cricket: what the bowler sends down, which stroke it becomes, where it goes and who gets to it. No scene nodes here, so it can be tested alone.

const OFF_LIMIT := 1.35
## name: [contact ahead of the batter off the front foot, the same off the back foot, sideways reach that suits it: from, to]
const STROKES := {
	"drive": [0.66, 0.10, 0.12, 0.72], "loft": [0.72, 0.16, 0.10, 0.70], "defend": [0.60, 0.06, 0.05, 0.75],
	"cut": [0.12, 0.08, 0.62, 1.28], "late cut": [-0.20, -0.22, 0.45, 1.20], "pull": [0.50, 0.42, 0.02, 0.85], "flick": [0.50, 0.08, -0.22, 0.42],
}
const CLOSE := ["keeper", "slip", "first slip", "second slip", "gully", "bowler"]
const LEAD := 0.20                    # seconds from the swipe to the bat meeting the ball

## Ten fielders for each setting; the bowler makes eleven. x, z in metres, off side is -x, the batter is at -z.
const FIELDS := {
	"Balanced": {
		"keeper": Vector2(-0.55, -20.0), "slip": Vector2(-2.6, -20.4), "point": Vector2(-26, -9), "cover": Vector2(-25, 7),
		"mid-off": Vector2(-11, 23), "mid-on": Vector2(13, 22), "midwicket": Vector2(26, 5), "deep square leg": Vector2(52, -20),
		"third man": Vector2(-28, -53), "long-on": Vector2(24, 55)},
	"Attacking": {
		"keeper": Vector2(-0.55, -20.0), "first slip": Vector2(-2.5, -20.4), "second slip": Vector2(-4.3, -20.0), "gully": Vector2(-12.5, -17.0),
		"point": Vector2(-25, -7), "cover": Vector2(-24, 8), "mid-off": Vector2(-10, 22), "mid-on": Vector2(12, 21), "midwicket": Vector2(25, 4),
		"fine leg": Vector2(30, -50)},
	"Defensive": {
		"keeper": Vector2(-0.55, -20.0), "point": Vector2(-27, -10), "extra cover": Vector2(-24, 12), "midwicket": Vector2(26, 6), "fine leg": Vector2(22, -24),
		"deep cover": Vector2(-54, 12), "long-off": Vector2(-24, 57), "long-on": Vector2(24, 57), "deep midwicket": Vector2(54, 14), "third man": Vector2(-30, -52)},
}

## What a player bowler can choose. swing: m/s^2 sideways; cut: m/s sideways off the pitch. - is away from a right-hander.
const BALLS := {
	"FAST": {"kph": 140.0, "swing": 0.0, "seam": 0.0, "hop": 0.66}, "OUTSWING": {"kph": 129.0, "swing": -8.0, "seam": -0.15, "hop": 0.63},
	"INSWING": {"kph": 129.0, "swing": 8.0, "seam": 0.15, "hop": 0.63}, "CUTTER": {"kph": 120.0, "swing": 0.0, "seam": -1.5, "hop": 0.64},
	"SLOWER": {"kph": 98.0, "swing": 1.5, "seam": 0.5, "hop": 0.62},
}

## The ball a player sends down. err: seconds late (+) or early (-) on the release tap; beyond NO_BALL the front foot is over the line.
const NO_BALL := 0.105
static func player_ball(kind: String, aim: Vector2, err: float, rng: RandomNumberGenerator, pace: float) -> Dictionary:
	var b: Dictionary = BALLS[kind]; var e := clampf(absf(err) / 0.30, 0.0, 1.0); var sweet := absf(err) < 0.035
	var d := {"kind": kind.to_lower() if kind != "SLOWER" else "slower ball", "kph": (b["kph"] + (3.0 if sweet else 0.0) - e * 9.0 + rng.randf_range(-1.5, 1.5)) * pace,
		"swing": b["swing"] * (1.12 if sweet else 1.0 - e * 0.7), "seam": b["seam"] * (1.12 if sweet else 1.0 - e * 0.7), "hop": b["hop"]}
	d["x"] = aim.x + rng.randfn(0.0, 0.02 + e * 0.26); d["z"] = aim.y + rng.randfn(0.0, 0.08 + e * 0.8) + signf(err) * -e * 1.6      # early goes full, late drops short
	d["z"] = clampf(d["z"], -9.4, 4.5)
	d["word"] = "NO BALL" if err > NO_BALL else ("PERFECT" if sweet else ("GOOD" if absf(err) < 0.085 else ("EARLY" if err < 0 else "LATE")))
	return d

static func length_name(z: float) -> String:
	return "Full toss" if z < -9.0 else ("Yorker" if z < -7.6 else ("Full" if z < -5.0 else ("Good length" if z < -2.0 else ("Back of a length" if z < 0.4 else "Short"))))

static func pick_ball(rng: RandomNumberGenerator, n: int, pace: float, need: int) -> Dictionary:
	var kinds := [["good length", 32], ["full", 20], ["short", 16], ["yorker", 10 + n * 2], ["slower ball", 9 + n], ["wide of off", 10]]
	var sum := 0; for k in kinds: sum += k[1]
	var roll := rng.randi_range(0, sum - 1); var kind := ""
	for k in kinds:
		roll -= k[1]
		if roll < 0: kind = k[0]; break
	var d := {"kind": kind, "kph": rng.randf_range(122, 138) * pace, "x": rng.randf_range(-0.32, 0.08), "swing": [-1, 1][rng.randi() % 2] * rng.randf_range(2.0, 8.5), "seam": rng.randf_range(-0.55, 0.55), "hop": rng.randf_range(0.60, 0.68)}
	match kind:
		"good length": d["z"] = rng.randf_range(-4.2, -2.4)
		"full": d["z"] = rng.randf_range(-6.6, -5.2); d["swing"] *= 1.25
		"short": d["z"] = rng.randf_range(0.6, 2.4); d["swing"] *= 0.4; d["hop"] -= rng.randf_range(0.04, 0.12)
		"yorker": d["z"] = rng.randf_range(-8.6, -7.9); d["x"] = rng.randf_range(-0.16, 0.10)
		"slower ball": d["z"] = rng.randf_range(-5.4, -3.0); d["kph"] *= 0.76; d["seam"] = rng.randf_range(-1.0, 1.0)
		"wide of off": d["z"] = rng.randf_range(-4.8, -1.6); d["x"] = rng.randf_range(-0.72, -0.46); d["swing"] = rng.randf_range(-2.0, 0.8)
	d["x"] += d["swing"] * 0.008           # swing carries it a little further
	return d

## How well a foot suits the length: forward to the full ball, back to the short one. bz: where it bounced.
static func foot_fit(back: bool, bz: float) -> float:
	return 1.0 - smoothstep(-3.6, -6.2, bz) * 0.6 if back else 1.0 - smoothstep(-2.2, 0.8, bz) * 0.5
static func best_foot(bz: float) -> bool: return bz > -2.0

## angle: 0 straight back past the bowler, + off side, - leg side, 180 behind.
static func pick_stroke(angle: float, height: float, wide: float, loft: bool, tap: bool) -> String:
	if tap: return "defend"
	if angle < -38.0: return "pull" if height > 0.68 else "flick"
	if angle > 118.0: return "late cut"
	if angle > 62.0 or (angle > 34.0 and (wide > 0.74 or height > 0.80)): return "cut"
	return "loft" if loft else "drive"

## The meeting of bat and ball. o: angle, err (seconds late +, early -), wide (ball to the off side of the batter), height, loft, soft, fit (footwork 0..1), window.
static func strike(kind: String, o: Dictionary, rng: RandomNumberGenerator) -> Dictionary:
	var err: float = o["err"]; var window: float = o["window"]; var wide: float = o["wide"]; var height: float = o["height"]; var angle: float = o["angle"]
	var loft: bool = o["loft"]; var soft: bool = o.get("soft", false); var fit: float = o.get("fit", 1.0)
	var e := absf(err) / window
	var lo: float = STROKES[kind][2]; var hi: float = STROKES[kind][3]
	var off := maxf(0.0, maxf(lo - wide, wide - hi))
	var suit := clampf(1.0 - off / 0.38, 0.0, 1.0)
	if kind in ["drive", "loft"] and height > 0.95: suit *= clampf(1.0 - (height - 0.95) * 1.2, 0.35, 1.0)
	if kind in ["cut", "pull"] and height < 0.40: suit *= clampf(0.45 + height, 0.4, 1.0)
	var word := "PERFECT" if e < 0.26 else ("GOOD" if e < 0.58 else ("EARLY" if err < 0 else "LATE"))
	var res := {"word": word, "contact": "none", "q": 0.0, "vel": Vector3.ZERO, "suit": suit, "fit": fit}
	if e > 1.38 or suit <= 0.02 or wide > OFF_LIMIT: return res
	if kind == "defend":
		if e > 1.15: return res
		res["contact"] = "soft"; res["q"] = 0.6
		res["vel"] = heading(rng.randf_range(-35, 35)) * rng.randf_range(3.0, 6.5) + Vector3(0, -0.6, 0)
		return res
	if e > 1.0 or suit < 0.22:                             # off the edge
		res["contact"] = "edge"
		var fine := rng.randf_range(148, 176) if rng.randf() < 0.72 else -rng.randf_range(140, 172)
		res["vel"] = heading(fine) * rng.randf_range(17, 26); res["vel"].y = rng.randf_range(-1.5, 5.0)
		return res
	var q := (1.0 - 0.72 * pow(e, 1.5)) * (0.45 + 0.55 * suit)
	if e < 0.26 and suit > 0.8: q = 1.0
	q *= 0.55 + 0.45 * fit
	res["contact"] = "middle" if q > 0.72 else "ok"; res["q"] = q
	var dir := angle + err / window * 24.0 * (1.0 if angle >= -100 else -1.0) + rng.randf_range(-4, 4) * (1.6 - q)
	var v: float; var lift: float
	if loft:
		v = lerpf(14.0, 35.0, q) * (0.90 if kind in ["cut", "late cut", "flick"] else 1.0); lift = 36.0 + rng.randf_range(-4, 4) + (1.0 - q) * rng.randf_range(-8, 20)
	else:
		v = lerpf(10.0, 34.0, q); lift = rng.randf_range(-6, 2) + (rng.randf_range(0, 16) if q < 0.55 else 0.0)
		if kind == "pull": lift += 3.0
	if soft: v = v * 0.48; lift = minf(lift, 18.0) if loft else -4.0       # placed, not hit
	if kind == "late cut": v = minf(v, 24.0)
	var l := deg_to_rad(lift)
	res["vel"] = heading(dir) * v * cos(l) + Vector3(0, v * sin(l), 0)
	res["dir"] = dir
	return res

static func heading(a: float) -> Vector3: return Vector3(-sin(deg_to_rad(a)), 0, cos(deg_to_rad(a)))

## Who fields it. Returns {what: four/six/catch/drop/stop, by, t, at, runs}
static func field(path: Dictionary, homes: Dictionary, rng: RandomNumberGenerator, edge := false) -> Dictionary:
	var pts: PackedVector3Array = path["pts"]; var rope: int = path["rope"]
	var first: int = path["bounces"][0] if not path["bounces"].is_empty() else 100000
	var last := rope if rope > 0 else pts.size() - 1
	var best := {"t": 1e9}
	for name in homes:
		var h: Vector2 = homes[name]; var h3 := Vector3(h.x, 0, h.y)
		var close: bool = name in CLOSE
		var react := 0.22 if close else 0.48
		for i in range(6, last + 1, 2):
			var t := i * Ball.HSTEP
			if t >= best["t"]: break
			var p := pts[i]
			if p.y > (2.35 if i < first else 1.6): continue
			var run := maxf(0.0, t - react) * 5.8
			var gap := Vector2(p.x - h3.x, p.z - h3.z).length()
			if gap <= run + (0.70 if not close else 0.85): best = {"t": t, "by": name, "p": p, "air": i < first, "i": i, "stretch": gap / (run + 0.70)}; break
	if best["t"] > 1e8:
		return {"what": "six" if path["six"] else "four", "t": rope * Ball.HSTEP, "by": "", "at": pts[last], "runs": 6 if path["six"] else 4}
	var i: int = best["i"]; var sp := (pts[mini(i + 1, pts.size() - 1)] - pts[i - 1]).length() / (2.0 * Ball.HSTEP)
	if best["air"]:
		var hold := clampf(1.12 - sp / 62.0 - maxf(0.0, best["stretch"] - 0.8) * 1.4, 0.25, 0.97)
		var ok := rng.randf() < hold
		return {"what": "catch" if ok else "drop", "t": best["t"], "by": best["by"], "at": best["p"], "runs": 0 if ok else 1}
	var ends := minf(Vector2(best["p"].x, best["p"].z + 10).length(), Vector2(best["p"].x, best["p"].z - 10).length())
	var total: float = best["t"] + 1.0 + ends / 27.0
	var runs := clampi(int((total - 0.2) / 2.35), 0, 3)
	if ends < 11.0 or best["by"] in CLOSE: runs = 0
	return {"what": "stop", "t": best["t"], "by": best["by"], "at": best["p"], "runs": runs}

## A ball nobody hit. bx = batter's x; returns "bowled", "lbw", "pad", "wide" or "through".
static func beaten(path: Dictionary, bx: float, bz: float, stroke: bool) -> Dictionary:
	var tp := Ball.time_at_z(path, bz + 0.15); var p := Ball.at(path, tp)
	var ts := Ball.time_at_z(path, -Ground.STUMP_Z); var s := Ball.at(path, ts)
	var hits := absf(s.x) < 0.114 + Ball.R and s.y < 0.74
	var reach := bx - p.x                                    # to the off side of the batter's feet
	if reach > -0.20 and reach < 0.17 and p.y < 0.62:
		var pitched: Vector3 = path["pts"][path["bounce_i"]]
		if hits and pitched.x < 0.115 and (p.x > -0.15 or not stroke): return {"what": "lbw", "t": tp, "at": p}
		return {"what": "pad", "t": tp, "at": p}
	if hits: return {"what": "bowled", "t": ts, "at": s}
	var c := Ball.at(path, Ball.time_at_z(path, -Ground.CREASE_Z))
	if c.x < -1.0 or c.x > 0.95 or c.y > 2.1: return {"what": "wide", "t": Ball.time_at_z(path, -19.4), "at": s}
	return {"what": "through", "t": Ball.time_at_z(path, -19.4), "at": s}
