class_name Ai
extends RefCounted
## The computer's batter: reads the ball imperfectly, picks a gap, and mistimes it more when the ball is good.

const SKILL := [0.094, 0.077, 0.064]          # spread of timing error in seconds: Gentle, Club, Fierce

## Where the ball would pass the bat if it did nothing after pitching: what the batter lines up for.
static func seen_x(path: Dictionary, z: float) -> float:
	var pts: PackedVector3Array = path["pts"]; var bi: int = path["bounce_i"]
	var a := pts[int(bi * 0.45)]; var b := pts[int(bi * 0.75)]
	return b.x + (b.x - a.x) / (b.z - a.z) * (z - b.z)

## s: need, balls, wickets_left, target (0 = batting first), level, last_kph, repeat (same ball as before), homes, x (batter now), z
static func plan(path: Dictionary, s: Dictionary, rng: RandomNumberGenerator) -> Dictionary:
	var z: float = s["z"]; var guess := seen_x(path, z + 0.4)
	var bz: float = (path["pts"][path["bounce_i"]] as Vector3).z
	var stand := clampf(guess + 0.42, s["x"] - 0.34, s["x"] + 0.34)
	var c := Ball.at(path, Ball.time_at_z(path, z + 0.4)); var wide := stand - c.x
	var dev := absf(c.x - guess)
	var rate: float = float(s["need"]) / maxf(1.0, s["balls"]) if s["target"] > 0 else 2.1
	var out := {"x": clampf(stand, -0.3, 1.05), "back": Rules.best_foot(bz) if rng.randf() < [0.75, 0.88, 0.96][s["level"]] else not Rules.best_foot(bz), "loft": false, "tap": false, "soft": false, "angle": 0.0, "err": 0.0, "play": true}
	if wide > 1.25 or (wide < -0.35 and c.y > 1.2) or c.y > 1.85: out["play"] = false; return out
	var good := bz > -5.2 and bz < -1.8 and wide < 0.7
	if good and rate < 1.0 and rng.randf() < 0.45: out["tap"] = true
	var lo := -35.0; var hi := 50.0
	if wide > 0.62: lo = 40.0; hi = 112.0
	elif wide < 0.28 or (c.y > 0.95 and wide < 0.6): lo = -110.0; hi = -25.0
	var best := -1.0
	for i in 5:                                             # look for the biggest gap
		var a := rng.randf_range(lo, hi); var gap := 40.0
		for h: Vector2 in s["homes"].values():
			var d := Vector2(h.x - out["x"], h.y - z); if d.length() < 12.0: continue
			gap = minf(gap, absf(rad_to_deg(angle_difference(deg_to_rad(a), atan2(-d.x, d.y)))) * (1.0 if d.length() < 40.0 else 1.6))
		var v := gap + rng.randf() * 14.0
		if v > best: best = v; out["angle"] = a
	var fancy := clampf((rate - 1.1) * 0.24 + (0.12 if c.y > 0.3 and c.y < 0.8 and not good else 0.0) - (0.12 if s["wickets_left"] <= 1 else 0.0), 0.05, 0.72)
	if s["balls"] <= 1 and s["target"] > 0: fancy = 0.0 if s["need"] <= 1 else (0.9 if s["need"] >= 5 else 0.3)
	out["loft"] = rng.randf() < fancy
	if not out["loft"] and rate < 1.4 and rng.randf() < 0.35: out["soft"] = true
	var spread: float = SKILL[s["level"]]
	spread *= 1.0 + minf(dev / 0.22, 1.3) * 0.65 + maxf(0.0, (path["kph"] - 124.0) / 42.0)
	spread *= 1.7 if bz < -7.5 else (0.62 if bz < -4.9 else (1.35 if bz < -1.7 else (0.9 if bz < 0.2 else 1.15)))      # yorkers and good length are hard to time, half-volleys are not
	if wide > 0.62 and not good: spread *= 0.8
	if s.get("repeat", false): spread *= 0.72                # seen it already
	var bias := 0.0
	if s["last_kph"] > 0.0: bias = clampf((path["kph"] - s["last_kph"]) * 0.0021, -0.075, 0.045) * rng.randf_range(0.4, 1.0)
	out["err"] = clampf(rng.randfn(bias, spread), -0.19, 0.17)
	return out
