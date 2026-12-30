extends SceneTree
## Records real physics throws of four cowries, for the game to play back.
##   godot --headless --fixed-fps 60 --path app -s tools/record_throws.gd
##
## Each shell is a RigidBody3D that is symmetrical top to bottom. So the game can decide the result
## first and then turn a shell over inside its body: the flight is the same and it lands the way
## the result says. A clip number and the four faces describe a throw completely, which is all that
## an online game would have to send.
##
## Units: half a shell length. The tray floor is y = 0.

const TICKS := 240
const FPS := 60
const FRAMES := 66          # 1.1 seconds
const WANT := 72
const LANES := 12
const WALL := Vector2(6.0, 1.72)
const GRAVITY := 150.0
const HALF := Vector3(1.0, 0.475, 0.64)
const OUT := "res://assets/throws/throws.bin"

var lanes := []
var clips := []
var tick := 0
var batch := 0
var rng := RandomNumberGenerator.new()
var why := {}


func _initialize() -> void:
	rng.seed = 27
	Engine.physics_ticks_per_second = TICKS
	Engine.max_physics_steps_per_frame = 16
	PhysicsServer3D.area_set_param(root.world_3d.space, PhysicsServer3D.AREA_PARAM_GRAVITY, GRAVITY)
	var mat := PhysicsMaterial.new()
	mat.friction = 0.55
	mat.bounce = 0.30
	var hull := ConvexPolygonShape3D.new()
	var pts := PackedVector3Array()
	for i in 9:
		var a := PI * i / 8.0
		for j in 14:
			var b := TAU * j / 14.0
			var up := sin(a) * sin(b)
			# flatter than an egg above and below, like the real shell's base
			pts.append(Vector3(-cos(a), signf(up) * pow(absf(up), 0.55), sin(a) * cos(b)) * HALF)
	hull.points = pts
	for l in LANES:
		var at := Vector3(l * 40.0, 0, 0)
		var walls := StaticBody3D.new()
		walls.position = at
		walls.physics_material_override = mat
		for w in [[Vector3(0, -1, 0), Vector3(30, 2, 30)], [Vector3(WALL.x + 1, 10, 0), Vector3(2, 24, 30)],
				[Vector3(-WALL.x - 1, 10, 0), Vector3(2, 24, 30)], [Vector3(0, 10, WALL.y + 1), Vector3(30, 24, 2)],
				[Vector3(0, 10, -WALL.y - 1), Vector3(30, 24, 2)]]:
			var cs := CollisionShape3D.new()
			var box := BoxShape3D.new()
			box.size = w[1]
			cs.shape = box
			cs.position = w[0]
			walls.add_child(cs)
		root.add_child(walls)
		var bodies := []
		for i in 4:
			var b := RigidBody3D.new()
			var cs := CollisionShape3D.new()
			cs.shape = hull
			b.add_child(cs)
			b.physics_material_override = mat
			b.continuous_cd = true
			b.can_sleep = false
			b.contact_monitor = true
			b.max_contacts_reported = 6
			b.angular_damp = 2.6
			root.add_child(b)
			bodies.append(b)
		lanes.append({"at": at, "bodies": bodies})
	_launch()
	physics_frame.connect(_tick)


func _launch() -> void:
	tick = 0
	batch += 1
	for lane in lanes:
		lane.frames = []
		lane.hits = []
		lane.last = []
		var lean := rng.randf_range(-1.0, 1.0)
		for i in 4:
			var b: RigidBody3D = lane.bodies[i]
			var side := Vector3((i % 2) * 2.0 - 1.0, 0, (i / 2) * 2.0 - 1.0)
			var pos := Vector3(side.x * 1.12 + lean * 0.8, 1.1 + rng.randf() * 0.2, side.z * 0.72)
			var turn := Basis(Vector3.UP, rng.randf_range(-0.35, 0.35)) * Basis(Vector3.RIGHT, rng.randf_range(-0.5, 0.5))
			var vel := Vector3(side.x * rng.randf_range(2.0, 8.5) + lean * 4.0, rng.randf_range(25.0, 32.0),
				side.z * rng.randf_range(0.2, 2.6))
			var spin := Vector3(rng.randf_range(12, 26) * (1 if rng.randf() < 0.5 else -1), rng.randf_range(-9, 9),
				rng.randf_range(-10, 10))
			PhysicsServer3D.body_set_state(b.get_rid(), PhysicsServer3D.BODY_STATE_TRANSFORM, Transform3D(turn, lane.at + pos))
			b.global_transform = Transform3D(turn, lane.at + pos)
			b.linear_velocity = vel
			b.angular_velocity = spin
			lane.last.append(vel)


func _tick() -> void:
	var step := TICKS / FPS
	# the wobble dies away quicker than on real wood, so that a throw is read within the second
	var calm := smoothstep(0.42, 0.90, float(tick) / TICKS)
	for lane in lanes:
		var poses := []
		for i in 4:
			var b: RigidBody3D = lane.bodies[i]
			# a sudden change of speed that gravity does not explain is a knock
			var jolt: float = (b.linear_velocity - lane.last[i] + Vector3(0, GRAVITY / TICKS, 0)).length()
			if tick > 6 and jolt > 3.0:
				var shell := false
				for c in b.get_colliding_bodies():
					shell = shell or c is RigidBody3D
				lane.hits.append([tick / step, jolt, 1 if shell else 0])
			lane.last[i] = b.linear_velocity
			b.linear_damp = calm * 9.0
			b.angular_damp = 1.5 + calm * 9.0
			if b.global_position.y < 1.4:
				var up := b.global_transform.basis.y * signf(b.global_transform.basis.y.y)
				b.apply_torque(up.cross(Vector3.UP) * calm * 60.0)
			poses.append(Transform3D(b.global_transform.basis.orthonormalized(), b.global_position - lane.at))
		if tick % step == 0 and lane.frames.size() < FRAMES:
			lane.frames.append(poses)
	tick += 1
	if tick >= FRAMES * step:
		for lane in lanes:
			_judge(lane)
		print("batch %d: %d clips, turned down %s" % [batch, clips.size(), why])
		if clips.size() >= WANT or batch >= 60:
			_save()
			quit()
			return
		_launch()


func _no(reason: String) -> void:
	why[reason] = why.get(reason, 0) + 1


func _judge(lane: Dictionary) -> void:
	var end: Array = lane.frames[FRAMES - 1]
	var before: Array = lane.frames[FRAMES - 13]
	for i in 4:
		var t: Transform3D = end[i]
		if absf(t.basis.y.y) < 0.90: return _no("not flat")
		if absf(t.origin.y - HALF.y) > 0.16: return _no("on top of another")
		if t.origin.distance_to(before[i].origin) > 0.30: return _no("still sliding")
		if (t.basis.x - before[i].basis.x).length() > 0.25: return _no("still turning")
		if absf(t.origin.x) > 5.0: return _no("in a corner")
		for j in i:
			if t.origin.distance_to(end[j].origin) < 1.45: return _no("touching")
	var shells := 0
	for h in lane.hits:
		shells += h[2]
	if shells == 0 and rng.randf() < 0.7: return _no("no knock between shells")
	# lay them perfectly still over the last few frames
	for f in range(FRAMES - 12, FRAMES):
		var k := smoothstep(0.0, 1.0, (f - FRAMES + 13) / 12.0)
		for i in 4:
			var t: Transform3D = lane.frames[f][i]
			var e: Transform3D = end[i]
			var up := Vector3.UP * signf(e.basis.y.y)
			var x := (e.basis.x - up * e.basis.x.dot(up)).normalized()
			var flat := Basis(x, up, x.cross(up))
			lane.frames[f][i] = Transform3D(Basis(t.basis.get_rotation_quaternion().slerp(flat.get_rotation_quaternion(), k)),
				t.origin.lerp(Vector3(e.origin.x, HALF.y, e.origin.z), k))
	clips.append({"frames": lane.frames, "hits": lane.hits})


func _save() -> void:
	var f := FileAccess.open(OUT, FileAccess.WRITE)
	clips = clips.slice(0, WANT)
	f.store_16(clips.size())
	f.store_16(FRAMES)
	for c in clips:
		for poses in c.frames:
			for t in poses:
				var q: Quaternion = t.basis.get_rotation_quaternion()
				for v in [t.origin.x, t.origin.y, t.origin.z, q.x, q.y, q.z, q.w]:
					f.store_half(v)
		# one knock per frame at most, the loudest
		var loud := {}
		for h in c.hits:
			if not loud.has(h[0]) or loud[h[0]][1] < h[1]:
				loud[h[0]] = h
		f.store_8(loud.size())
		for k in loud:
			f.store_8(k)
			f.store_8(clampi(int(loud[k][1] * 4.0), 0, 255))
			f.store_8(loud[k][2])
	f.close()
	print("saved %d clips" % clips.size())
