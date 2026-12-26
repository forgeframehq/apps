class_name Shells
extends Control
## The wooden tray and its four 3D cowries. The result is decided first; a recorded physics throw
## (tools/record_throws.gd) then plays with each shell turned inside its body so it lands that way.
##
## Place it so that `tray_rect` covers the tray picture; shells may fly well above it.

signal knock(strength: float)

const TRAY := Vector2(1080, 379)            # tray picture on screen (1368 x 480 at the board's scale)
const SKY := 470.0                          # room above the tray for the flight
const UNITS_WIDE := 14.07                   # shell units across 1080 px at the tray floor
const TILT := 16.0                          # the tray picture was rendered from this angle
const CAM_DISTANCE := 21.0
const REST_Y := 0.475

static var _clips := []
static var _known := ""                     # what this phone can draw, once found out

var _view: SubViewport
var _cam: Camera3D
var _nodes: Array[Node3D] = []
var _shadows: Array[MeshInstance3D] = []
var _mats: Array[StandardMaterial3D] = []
var _pose: Array[Transform3D] = []          # where each shell is now
var _trails: Array[Line2D] = []
var _sparks: CPUParticles2D
var _glow: TextureRect
var _shake := 0.0                           # 0..1, how hard the gathered shells rattle
var _gather_from: Array[Transform3D] = []
var _gather_to: Array[Transform3D] = []
var _gather := -1.0                         # seconds since gathering began, or -1
var _clip := {}
var _faces: Array[bool] = []
var _mirror := false
var _busy := false
var _flat: Array[Sprite2D] = []             # pictures standing in for the 3D shells, see _check_3d()


func _ready() -> void:
	size = Vector2(TRAY.x, TRAY.y + SKY)
	custom_minimum_size = size
	mouse_filter = MOUSE_FILTER_IGNORE
	_load_clips()

	_glow = UI.picture(UI.tex("glow"), Vector2.ZERO)
	_glow.stretch_mode = TextureRect.STRETCH_SCALE
	_glow.position = Vector2(90, SKY - 40)
	_glow.size = Vector2(TRAY.x - 180, TRAY.y + 60)
	_glow.modulate = Color(1, 0.75, 0.25, 0)
	add_child(_glow)

	for i in 4:
		var l := Line2D.new()
		l.width = 74
		var w := Curve.new()
		w.add_point(Vector2(0, 0.45))
		w.add_point(Vector2(1, 1))
		l.width_curve = w
		var g := Gradient.new()
		g.set_color(0, Color(1.0, 0.55, 0.12, 0.10))
		g.set_color(1, Color(1.0, 0.80, 0.36, 0.95))
		l.gradient = g
		l.texture = _soft_edge()
		l.texture_mode = Line2D.LINE_TEXTURE_STRETCH
		l.joint_mode = Line2D.LINE_JOINT_ROUND
		l.material = CanvasItemMaterial.new()
		l.material.blend_mode = CanvasItemMaterial.BLEND_MODE_ADD
		add_child(l)
		_trails.append(l)

	var box := SubViewportContainer.new()
	box.stretch = true
	box.size = size
	box.mouse_filter = MOUSE_FILTER_IGNORE
	add_child(box)
	_view = SubViewport.new()
	_view.transparent_bg = true
	_view.own_world_3d = true
	_view.msaa_3d = Viewport.MSAA_4X
	_view.render_target_update_mode = SubViewport.UPDATE_ALWAYS
	box.add_child(_view)
	_build_scene()

	_sparks = CPUParticles2D.new()
	_sparks.emitting = false
	_sparks.one_shot = true
	_sparks.amount = 60
	_sparks.lifetime = 1.0
	_sparks.explosiveness = 0.9
	_sparks.texture = UI.tex("glow")
	_sparks.spread = 180
	_sparks.initial_velocity_min = 160
	_sparks.initial_velocity_max = 620
	_sparks.gravity = Vector2(0, 700)
	_sparks.scale_amount_min = 0.05
	_sparks.scale_amount_max = 0.16
	_sparks.color = Color(1, 0.82, 0.38)
	_sparks.emission_shape = CPUParticles2D.EMISSION_SHAPE_RECTANGLE
	_sparks.emission_rect_extents = Vector2(330, 60)
	_sparks.position = Vector2(TRAY.x / 2, SKY + TRAY.y / 2)
	_sparks.material = CanvasItemMaterial.new()
	_sparks.material.blend_mode = CanvasItemMaterial.BLEND_MODE_ADD
	add_child(_sparks)

	# to begin with they lie in the tray, two up and two down
	var c: Dictionary = _clips[0]
	for i in 4:
		_pose[i] = _turned(c.frames[-1][i], i % 2 == 0, c.frames[-1][i])
	_apply()
	_check_3d()


## Some phones cannot draw the 3D view and show nothing at all, without any error. Look once at what
## came out; if it is empty, pictures of the shells follow the same recorded throw instead.
func _check_3d() -> void:
	if _known == "":
		var found := "flat"
		for way in ["3D", "3D without smoothing"]:
			if way != "3D":
				_view.msaa_3d = Viewport.MSAA_DISABLED
			for i in 6:
				await RenderingServer.frame_post_draw
				if not is_inside_tree(): return
			var seen: Image = _view.get_texture().get_image()
			if seen and not seen.is_empty() and not seen.is_invisible():
				found = way
				break
		_known = found
		print("Shells drawn as: ", _known)
	if _known == "flat":
		use_flat()
	elif _known != "3D":
		_view.msaa_3d = Viewport.MSAA_DISABLED


func use_flat() -> void:
	_view.get_parent().hide()
	_view.render_target_update_mode = SubViewport.UPDATE_DISABLED
	for i in 4:
		var shade := Sprite2D.new()
		shade.texture = UI.tex("glow")
		shade.modulate = Color(0.06, 0.02, 0.0, 0.8)
		add_child(shade)
		_flat.append(shade)
	for i in 4:
		var s := Sprite2D.new()
		add_child(s)
		_flat.append(s)
	move_child(_sparks, -1)
	_apply()


func _apply_flat() -> void:
	var per_unit := TRAY.x / UNITS_WIDE
	for i in 4:
		var t := _pose[i]
		var at := _cam.unproject_position(t.origin)
		var tip := _cam.unproject_position(t.origin + t.basis.x) - at
		var lift := clampf((t.origin.y - REST_Y) / 5.0, 0.0, 1.0)
		var s := _flat[4 + i]
		var up := t.basis.y.dot(_cam.basis.z)       # the back faces us when positive, the mouth when negative
		s.texture = UI.tex("shell_back" if up > 0 else "shell_mouth")
		var wide := per_unit * 2.0 / s.texture.get_width() * (1.0 + lift * 0.3)
		s.position = at
		s.rotation = tip.angle()
		s.scale = Vector2(wide * clampf(tip.length() / per_unit, 0.55, 1.15), wide * lerpf(0.78, 1.0, absf(up)))
		if t.basis.z.dot(_cam.basis.y) > 0 and up > 0: s.scale.y *= -1
		var sh := _flat[i]
		sh.position = _cam.unproject_position(_shadows[i].position)
		sh.rotation = -_shadows[i].rotation.y
		sh.scale = Vector2(per_unit * 2.9, per_unit * 2.1) / sh.texture.get_size() * (1.0 + lift * 0.25)
		sh.modulate.a = 0.9 - lift * 0.55


func _build_scene() -> void:
	var env := Environment.new()
	env.background_mode = Environment.BG_CLEAR_COLOR
	var sky := Sky.new()
	var sm := ProceduralSkyMaterial.new()
	sm.sky_top_color = Color("fff0d8")
	sm.sky_horizon_color = Color("e8a868")
	sm.ground_bottom_color = Color("5a2a10")
	sm.ground_horizon_color = Color("a8602c")
	sm.sun_angle_max = 0
	sky.sky_material = sm
	env.sky = sky
	env.ambient_light_source = Environment.AMBIENT_SOURCE_SKY
	env.ambient_light_energy = 0.62
	env.reflected_light_source = Environment.REFLECTION_SOURCE_SKY
	var we := WorldEnvironment.new()
	we.environment = env
	_view.add_child(we)
	for s in [[Vector3(-58, -35, 0), 0.95, Color("ffe6c0")], [Vector3(-35, 140, 0), 0.28, Color("ffc890")]]:
		var sun := DirectionalLight3D.new()
		sun.rotation_degrees = s[0]
		sun.light_energy = s[1]
		sun.light_color = s[2]
		_view.add_child(sun)

	# the view's centre is above the tray's centre, so aim that far up the floor plane
	var per_unit := TRAY.x / UNITS_WIDE
	var up := (size.y / 2 - (SKY + TRAY.y * 0.5)) / per_unit / cos(deg_to_rad(TILT))
	var aim := Vector3(0, 0, up)
	_cam = Camera3D.new()
	_cam.keep_aspect = Camera3D.KEEP_WIDTH
	_cam.fov = rad_to_deg(2 * atan(UNITS_WIDE / 2 / CAM_DISTANCE))
	_cam.rotation_degrees = Vector3(-90 + TILT, 0, 0)
	_cam.position = aim + _cam.basis.z * CAM_DISTANCE
	_view.add_child(_cam)

	var mesh: Mesh = load("res://assets/shell/cowrie.obj")
	var skin: Texture2D = load("res://assets/shell/cowrie.png")
	var dull: Texture2D = load("res://assets/shell/cowrie_rough.png")
	var blob := QuadMesh.new()
	blob.size = Vector2(2.9, 2.1)
	blob.orientation = PlaneMesh.FACE_Y
	for i in 4:
		var m := StandardMaterial3D.new()
		m.albedo_texture = skin
		m.roughness = 1.0
		m.roughness_texture = dull
		m.metallic_specular = 0.6
		m.emission = Color("ffb020")
		var n := MeshInstance3D.new()
		n.mesh = mesh
		n.material_override = m
		_view.add_child(n)
		_nodes.append(n)
		_mats.append(m)
		_pose.append(Transform3D())
		var sh := MeshInstance3D.new()
		sh.mesh = blob
		var sm2 := StandardMaterial3D.new()
		sm2.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
		sm2.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
		sm2.albedo_texture = UI.tex("glow")
		sm2.albedo_color = Color(0.06, 0.02, 0.0, 0.85)
		sh.material_override = sm2
		_view.add_child(sh)
		_shadows.append(sh)


static func _load_clips() -> void:
	if not _clips.is_empty():
		return
	var f := FileAccess.open("res://assets/throws/throws.bin", FileAccess.READ)
	var n := f.get_16()
	var frames := f.get_16()
	for c in n:
		var clip := {"frames": [], "hits": []}
		for k in frames:
			var four := []
			for i in 4:
				var p := Vector3(f.get_half(), f.get_half(), f.get_half())
				var q := Quaternion(f.get_half(), f.get_half(), f.get_half(), f.get_half()).normalized()
				four.append(Transform3D(Basis(q), p))
			clip.frames.append(four)
		for k in f.get_8():
			clip.hits.append([f.get_8(), f.get_8() / 4.0, f.get_8() == 1])
		_clips.append(clip)


## Body pose -> shell pose. `last` is the clip's final pose of the same body.
func _turned(t: Transform3D, mouth_up: bool, last: Transform3D) -> Transform3D:
	var out := t
	if (last.basis.y.y > 0) == mouth_up:
		out.basis = t.basis * Basis(Vector3.RIGHT, PI)
	return out


func _frame(k: float, i: int) -> Transform3D:
	var f: Array = _clip.frames
	var a := clampi(int(k), 0, f.size() - 1)
	var b := mini(a + 1, f.size() - 1)
	var t := _turned((f[a][i] as Transform3D).interpolate_with(f[b][i], k - int(k)), _faces[i], f[-1][i])
	if _mirror:
		var q := t.basis.get_rotation_quaternion()
		t = Transform3D(Basis(Quaternion(q.x, -q.y, -q.z, q.w)), t.origin * Vector3(-1, 1, 1))
	return t


# --- the throw -----------------------------------------------------------

func is_busy() -> bool:
	return _busy


## Cup the shells and rattle them until roll() is called.
func gather(faces: Array[bool]) -> void:
	_busy = true
	_faces = faces
	_clip = _clips.pick_random()
	_mirror = randf() < 0.5
	_gather_from = _pose.duplicate()
	_gather_to.clear()
	for i in 4:
		_gather_to.append(_frame(0, i))
	_gather = 0.0
	_glow_to(0.0)
	Sfx.rattle(true)


## 0.45 s to gather and shake, then launch, bounce and settle. Returns when they lie still.
func roll(golden: bool) -> void:
	var quick: bool = Prefs.v.quick_roll
	var hold := 0.12 if quick else 0.45
	while _gather < hold:
		await get_tree().process_frame
		if not is_inside_tree(): return
	_gather = -1.0
	Sfx.rattle(false)
	Sfx.play("whoosh")
	Prefs.buzz(18, 0.5)
	var speed := 2.3 if quick else 1.0
	var length: int = _clip.frames.size() - 1
	var k := 0.0
	var next_hit := 0
	var buzzes := 0
	for l in _trails:
		l.clear_points()
	while k < length:
		await get_tree().process_frame
		if not is_inside_tree(): return
		k = minf(k + get_process_delta_time() * 60.0 * speed, length)
		for i in 4:
			_pose[i] = _frame(k, i)
		_apply()
		_draw_trails(k)
		while next_hit < _clip.hits.size() and _clip.hits[next_hit][0] <= k:
			var h: Array = _clip.hits[next_hit]
			next_hit += 1
			var loud := clampf(h[1] / 34.0, 0.0, 1.0)
			if loud > 0.10:
				Sfx.play("shell" if h[2] else "wood", linear_to_db(0.25 + 0.75 * loud), randf_range(0.94, 1.06))
			if loud > 0.35 and buzzes < 5:
				buzzes += 1
				Prefs.buzz(int(8 + 14 * loud), 0.3 + 0.5 * loud)
			knock.emit(loud)
	for l in _trails:
		l.clear_points()
	if golden:
		_go_gold()
	_busy = false


func _go_gold() -> void:
	Sfx.play("golden")
	Prefs.buzz(90, 0.9)
	_sparks.restart()
	_glow_to(0.85)
	for m in _mats:
		m.emission_enabled = true
		m.emission_energy_multiplier = 0.0
		var tw := create_tween()
		tw.tween_property(m, "emission_energy_multiplier", 0.85, 0.15)
		tw.tween_property(m, "emission_energy_multiplier", 0.0, 1.1)
		tw.tween_callback(func(): m.emission_enabled = false)
	for i in range(4, _flat.size()):
		_flat[i].self_modulate = Color(1.7, 1.35, 0.7)
		create_tween().tween_property(_flat[i], "self_modulate", Color.WHITE, 1.2)


func _glow_to(a: float) -> void:
	var tw := create_tween()
	tw.tween_property(_glow, "modulate:a", a, 0.2)
	if a > 0:
		tw.tween_property(_glow, "modulate:a", 0.0, 1.3)


func _process(delta: float) -> void:
	if _gather < 0:
		return
	_gather += delta
	var t := smoothstep(0.0, 0.26, _gather)
	var rattle := smoothstep(0.12, 0.30, _gather)
	var now := _gather * 34.0
	for i in 4:
		var p := _gather_from[i].interpolate_with(_gather_to[i], t)
		var j := float(i) * 1.7
		p.origin.y += sin(t * PI) * 0.7 + rattle * absf(sin(now + j)) * 0.42
		p.origin.x += rattle * sin(now * 0.8 + j * 2) * 0.16
		p.origin.z += rattle * cos(now * 0.9 + j) * 0.10
		p.basis = Basis(Vector3(sin(j), cos(j), sin(j * 2)).normalized(), rattle * sin(now + j) * 0.32) * p.basis
		_pose[i] = p
	_apply()


func _apply() -> void:
	for i in 4:
		_nodes[i].transform = _pose[i]
		var o := _pose[i].origin
		var lift := clampf((o.y - REST_Y) / 5.0, 0.0, 1.0)
		var sh := _shadows[i]
		sh.position = Vector3(clampf(o.x + lift * 0.9, -5.7, 5.7), 0.015 + i * 0.004, clampf(o.z + lift * 0.4, -1.4, 1.4))
		var along := _pose[i].basis.x
		sh.rotation.y = -atan2(along.z, along.x)
		sh.scale = Vector3.ONE * (1.0 + lift * 0.25)
		sh.material_override.albedo_color.a = 0.95 - lift * 0.55
	if not _flat.is_empty():
		_apply_flat()


## Bright along the middle, nothing at the edges.
func _soft_edge() -> Texture2D:
	var g := Gradient.new()
	g.offsets = PackedFloat32Array([0.0, 0.30, 0.5, 0.70, 1.0])
	g.colors = PackedColorArray([Color(1, 1, 1, 0), Color(1, 1, 1, 0.22), Color.WHITE, Color(1, 1, 1, 0.22), Color(1, 1, 1, 0)])
	var t := GradientTexture2D.new()
	t.gradient = g
	t.width = 8
	t.height = 64
	t.fill_from = Vector2(0, 0)
	t.fill_to = Vector2(0, 1)
	return t


## A ribbon of light behind each shell, taken from the recording so it is smooth at any frame rate.
func _draw_trails(k: float) -> void:
	var fade := 1.0 - smoothstep(26.0, 46.0, k)
	for i in 4:
		var l := _trails[i]
		l.clear_points()
		if fade <= 0.0:
			continue
		l.modulate.a = fade
		for n in 17:
			var at := k - 26.0 * (1.0 - n / 16.0)
			if at >= 0.0:
				l.add_point(_cam.unproject_position(_frame(at, i).origin))
