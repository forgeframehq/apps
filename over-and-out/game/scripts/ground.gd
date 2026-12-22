class_name Ground
extends Node3D
## The ground, stands, crowd, sky and light. Pitch runs along Z: batter's stumps at -10.06, bowler's at +10.06.

const RX := 64.0
const RZ := 69.0
const STUMP_Z := 10.06
const CREASE_Z := 8.84

var crowd_mat: ShaderMaterial
var sun: DirectionalLight3D
var crowd: MultiMesh
var hype := 0.0
var _hype_goal := 0.0
var stumps := {}          # "bat" / "bowl" -> Array of nodes, with home transforms
var _flying: Array = []

static func edge(dir: Vector2) -> float:          # metres from the centre to the rope along dir
	var d := dir.normalized()
	return 1.0 / sqrt(d.x * d.x / (RX * RX) + d.y * d.y / (RZ * RZ))

static func inside(p: Vector3) -> bool:
	return p.x * p.x / (RX * RX) + p.z * p.z / (RZ * RZ) < 1.0

func _ready() -> void:
	_light(); _turf(); _pitch_marks(); _rope(); _boards(); _stands(); _sheds(); _trees()
	stumps["bat"] = _stumps(-STUMP_Z); stumps["bowl"] = _stumps(STUMP_Z)

func _light() -> void:
	var e := Environment.new()
	var sky := Sky.new(); var pm := PanoramaSkyMaterial.new(); pm.panorama = load("res://art/sky.jpg"); pm.energy_multiplier = 1.0
	sky.sky_material = pm; sky.radiance_size = Sky.RADIANCE_SIZE_128
	e.background_mode = Environment.BG_SKY; e.sky = sky
	e.sky_rotation = Vector3(0, deg_to_rad(-90.0), 0)
	e.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	e.ambient_light_color = Color(0.72, 0.78, 0.90); e.ambient_light_energy = 0.46
	e.tonemap_mode = Environment.TONE_MAPPER_FILMIC; e.tonemap_white = 1.6
	e.adjustment_enabled = true; e.adjustment_contrast = 1.04; e.adjustment_saturation = 0.94
	e.fog_enabled = true; e.fog_light_color = Color(0.68, 0.79, 0.92); e.fog_density = 0.0009; e.fog_sky_affect = 0.0
	var w := WorldEnvironment.new(); w.environment = e; add_child(w)
	sun = DirectionalLight3D.new()
	sun.light_color = Color(1.0, 0.945, 0.84); sun.light_energy = 1.15
	add_child(sun); sun.look_at_from_position(Vector3(42, 46, -12), Vector3.ZERO)
	sun.shadow_enabled = true; sun.directional_shadow_mode = DirectionalLight3D.SHADOW_PARALLEL_2_SPLITS
	sun.directional_shadow_max_distance = 95.0; sun.directional_shadow_split_1 = 0.34
	sun.shadow_bias = 0.04; sun.shadow_normal_bias = 1.2; sun.shadow_opacity = 0.88

func _mesh(m: Mesh, mat: Material, at := Vector3.ZERO, shadow := false) -> MeshInstance3D:
	var n := MeshInstance3D.new(); n.mesh = m; n.material_override = mat; n.position = at
	n.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_ON if shadow else GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	add_child(n); return n

func _shader(code: String) -> ShaderMaterial:
	var s := Shader.new(); s.code = code
	var m := ShaderMaterial.new(); m.shader = s; return m

func _turf() -> void:
	var m := _shader("""
shader_type spatial;
render_mode specular_disabled;
uniform sampler2D grain : repeat_enable, filter_linear_mipmap_anisotropic;
varying vec3 w;
void vertex() { w = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz; }
void fragment() {
	vec2 p = w.xz;
	float big = texture(grain, p * 0.013).r, mid = texture(grain, p * 0.11).r, fine = texture(grain, p * 0.9).r;
	float stripe = smoothstep(-0.12, 0.12, sin(p.x * 0.7854));            // 4 m mown bands
	float inner = length(vec2(p.x, max(abs(p.y) - 9.0, 0.0)));
	vec3 c = mix(vec3(0.085, 0.215, 0.045), vec3(0.135, 0.290, 0.062), stripe);
	c = mix(c, c * vec3(1.12, 1.05, 0.9), smoothstep(27.6, 27.2, inner));      // shorter grass inside the ring
	c *= 0.78 + 0.26 * big + 0.20 * mid + 0.22 * fine;
	c = mix(c, vec3(0.24, 0.31, 0.10), 0.35 * smoothstep(0.62, 0.8, big));
	float sq = max(abs(p.x) - 13.0, abs(p.y) - 11.4);                         // the square, with neighbouring strips
	float strips = smoothstep(-0.1, 0.1, sin(p.x * 2.05));
	c = mix(c, mix(vec3(0.165, 0.270, 0.075), vec3(0.205, 0.285, 0.095), strips) * (0.8 + 0.4 * fine), smoothstep(0.15, -0.15, sq) * 0.6);
	float pit = max(abs(p.x) - 1.525, abs(p.y) - 11.3) + (fine - 0.5) * 0.10;
	vec3 clay = mix(vec3(0.50, 0.390, 0.235), vec3(0.60, 0.480, 0.305), mid) * (0.86 + 0.24 * fine);
	float crack = smoothstep(0.035, 0.0, abs(texture(grain, p * vec2(0.30, 0.16) + 0.3).r - 0.5)) * 0.16;
	float foot = exp(-pow((abs(p.y) - 8.6) / 0.7, 2.0)) * exp(-pow((abs(p.x) - 0.45) / 0.35, 2.0)) * (0.5 + mid);
	float green = smoothstep(0.52, 0.75, big + 0.25 * mid) * 0.25;
	clay = mix(clay, vec3(0.42, 0.46, 0.20), green) * (1.0 - crack - 0.22 * foot);
	c = mix(c, clay, smoothstep(0.05, -0.05, pit));
	float rope = length(p / vec2(64.0, 69.0));
	c = mix(c, c * vec3(0.80, 0.86, 0.80), smoothstep(1.0, 1.02, rope));
	ALBEDO = c; ROUGHNESS = 1.0;
}""")
	m.set_shader_parameter("grain", load("res://art/grain.png"))
	var pl := PlaneMesh.new(); pl.size = Vector2(210, 210); _mesh(pl, m)
	var far := StandardMaterial3D.new(); far.albedo_color = Color(0.16, 0.27, 0.10); far.roughness = 1.0
	var ring := PlaneMesh.new(); ring.size = Vector2(900, 900); _mesh(ring, far, Vector3(0, -0.25, 0))

func _pitch_marks() -> void:
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	for s in [-1.0, 1.0]:
		_flat(st, Vector2(-1.32, s * STUMP_Z), Vector2(1.32, s * STUMP_Z))
		_flat(st, Vector2(-1.83, s * CREASE_Z), Vector2(1.83, s * CREASE_Z))
		for x in [-1.32, 1.32]: _flat(st, Vector2(x, s * (CREASE_Z - 0.02)), Vector2(x, s * 11.2))
		for x in [-0.89, 0.89]: _flat(st, Vector2(x, s * CREASE_Z), Vector2(x, s * STUMP_Z), 0.025, Color(0.3, 0.55, 0.9))
	st.generate_normals()
	var m := StandardMaterial3D.new(); m.vertex_color_use_as_albedo = true; m.roughness = 1.0; m.cull_mode = BaseMaterial3D.CULL_DISABLED
	_mesh(st.commit(), m, Vector3(0, 0.012, 0))
	var dot := SurfaceTool.new(); dot.begin(Mesh.PRIMITIVE_TRIANGLES)       # fielding ring discs
	for i in 44:
		var a := TAU * i / 44.0; var c := Vector2(cos(a) * 27.4, sin(a) * 27.4); c.y += signf(c.y) * 9.0
		_flat(dot, c - Vector2(0.09, 0), c + Vector2(0.09, 0), 0.18)
	dot.generate_normals(); _mesh(dot.commit(), m, Vector3(0, 0.014, 0))

func _flat(st: SurfaceTool, a: Vector2, b: Vector2, wide := 0.05, c := Color(0.95, 0.95, 0.93)) -> void:
	var n := (b - a).normalized().orthogonal() * wide * 0.5
	var q := [a - n, b - n, b + n, a + n]
	st.set_color(c)
	for i in [0, 1, 2, 0, 2, 3]: st.add_vertex(Vector3(q[i].x, 0, q[i].y))

func _rope() -> void:
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	for i in 180:
		for k in 5:
			var v := []
			for q in [[i, k], [i + 1, k], [i + 1, k + 1], [i, k + 1]]:
				var a: float = TAU * q[0] / 180.0; var b: float = TAU * q[1] / 5.0; var r := 0.09
				v.append(Vector3(cos(a) * (RX + r * cos(b)), 0.08 + r * sin(b), sin(a) * (RZ + r * cos(b))))
			st.set_color(Color("ffd240") if (i / 6) % 2 == 0 else Color("f4f4f0"))
			for j in [0, 2, 1, 0, 3, 2]: st.add_vertex(v[j])
	st.generate_normals()
	var m := StandardMaterial3D.new(); m.vertex_color_use_as_albedo = true; m.cull_mode = BaseMaterial3D.CULL_DISABLED
	_mesh(st.commit(), m)

func _boards() -> void:
	# made-up sponsors, painted by tools/make_boards.py: 8 rows in one texture
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var n := 72
	for i in n:
		var a := TAU * i / n; var b := TAU * (i + 0.985) / n
		var p := Vector3(cos(a) * (RX + 4.0), 0, sin(a) * (RZ + 4.0)); var q := Vector3(cos(b) * (RX + 4.0), 0, sin(b) * (RZ + 4.0))
		if absf(p.x) < 9.0 and absf(q.x) < 9.0: continue                    # gap for the sight screens
		var row := float((i / 2 * 5) % 8) / 8.0; var h := Vector3(0, 1.0, 0)
		var u0 := 0.0 if i % 2 == 0 else 0.5
		var pts := [[p, u0, 1.0], [q, u0 + 0.5, 1.0], [q + h, u0 + 0.5, 0.0], [p + h, u0, 0.0]]
		var nn := -Vector3(cos((a + b) * 0.5), 0, sin((a + b) * 0.5))
		for j in [0, 1, 2, 0, 2, 3]:
			st.set_normal(nn); st.set_uv(Vector2(pts[j][1], row + pts[j][2] / 8.0)); st.add_vertex(pts[j][0])
	var m := StandardMaterial3D.new(); m.albedo_texture = load("res://art/boards.png"); m.cull_mode = BaseMaterial3D.CULL_DISABLED
	m.emission_enabled = true; m.emission_texture = m.albedo_texture; m.emission_energy_multiplier = 0.25; m.roughness = 0.6
	_mesh(st.commit(), m)
	for s in [-1.0, 1.0]:                                                    # sight screens, dark for a white ball
		var b := BoxMesh.new(); b.size = Vector3(13, 6.4, 0.3)
		var w := StandardMaterial3D.new(); w.albedo_color = Color(0.045, 0.075, 0.10); w.roughness = 1.0
		_mesh(b, w, Vector3(0, 3.6, s * (RZ + 6.0)))
		for x in [-5.0, 5.0]:
			var l := BoxMesh.new(); l.size = Vector3(0.25, 1.2, 0.25); _mesh(l, Player.plain("dark", Color("2a3440")), Vector3(x, 0.4, s * (RZ + 6.0)))

func _quad(st: SurfaceTool, a: Vector3, b: Vector3, c: Vector3, d: Vector3, col: Color) -> void:
	st.set_color(col)
	for v in [a, b, c, a, c, d]: st.add_vertex(v)

## Blocks of raked seating round the oval, a second tier and roof on some, open grass banks between.
func _stands() -> void:
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var seats: Array[Transform3D] = []; var cols: Array[Color] = []
	var rng := RandomNumberGenerator.new(); rng.seed = 21
	var shirts := [Color("1f6fb8"), Color("ffd240"), Color("f3f4f0"), Color("d8452f"), Color("2f4a63"), Color("e98d2c"), Color("3f9b63"), Color("b8c4cc"), Color("7a3b8f")]
	var conc := Color(0.62, 0.66, 0.70); var dark := Color(0.22, 0.27, 0.33); var seat_c := Color(0.10, 0.36, 0.52)
	var blocks := 26
	for b in blocks:
		var a0 := TAU * (b + 0.04) / blocks; var a1 := TAU * (b + 0.96) / blocks; var am := (a0 + a1) * 0.5
		var bank := b % 13 in [3, 9]
		var tall := b % 13 in [0, 1, 5, 6, 7, 12]
		var P := func(a: float, out: float, y: float) -> Vector3: return Vector3(cos(a) * (RX + out), y, sin(a) * (RZ + out))
		var face := atan2(-cos(am), -sin(am))
		if bank:
			_quad(st, P.call(a0, 8.0, -0.2), P.call(a1, 8.0, -0.2), P.call(a1, 26.0, 5.0), P.call(a0, 26.0, 5.0), Color(0.15, 0.29, 0.08))
			for i in 60:
				var a := lerpf(a0, a1, rng.randf()); var o := rng.randf_range(9.0, 24.0)
				seats.append(Transform3D(Basis(Vector3.UP, face + rng.randf_range(-0.3, 0.3)), P.call(a, o, (o - 8.0) / 18.0 * 5.2 - 0.35))); cols.append(shirts[rng.randi() % shirts.size()])
			continue
		var tiers := [[9.0, 1.6, 12]] if not tall else [[9.0, 1.6, 11], [18.5, 9.4, 11]]
		for t: Array in tiers:
			var o0: float = t[0]; var y0: float = t[1]; var rows: int = t[2]
			_quad(st, P.call(a0, o0, y0 - 1.6 if y0 < 3 else y0 - 1.1), P.call(a1, o0, y0 - 1.6 if y0 < 3 else y0 - 1.1), P.call(a1, o0, y0 + 0.75), P.call(a0, o0, y0 + 0.75), Color(0.13, 0.42, 0.60) if y0 > 3 else Color(0.86, 0.89, 0.91))
			for r in rows:
				var o := o0 + 0.4 + r * 0.85; var y := y0 + r * 0.5
				_quad(st, P.call(a0, o, y), P.call(a1, o, y), P.call(a1, o + 0.85, y), P.call(a0, o + 0.85, y), conc)
				_quad(st, P.call(a0, o + 0.85, y), P.call(a1, o + 0.85, y), P.call(a1, o + 0.85, y + 0.5), P.call(a0, o + 0.85, y + 0.5), seat_c if r % 2 == 0 else seat_c.lightened(0.08))
				var wide: float = (P.call(a0, o, y) as Vector3).distance_to(P.call(a1, o, y))
				var n := int(wide / 0.62)
				for i in n:
					var u := (i + 0.5) / n
					if absf(u - 0.33) < 0.03 or absf(u - 0.67) < 0.03: continue      # aisles
					if rng.randf() > 0.84: continue
					seats.append(Transform3D(Basis(Vector3.UP, face + rng.randf_range(-0.25, 0.25)), P.call(lerpf(a0, a1, u), o + 0.45, y + rng.randf_range(-0.06, 0.05))))
					cols.append(shirts[rng.randi() % shirts.size()] if rng.randf() > 0.42 else shirts[0 if b % 2 == 0 else 1])
			var back: float = o0 + 0.4 + rows * 0.85; var yb: float = y0 + rows * 0.5
			for a: float in [a0, a1]:                                              # side walls
				_quad(st, P.call(a, o0, -0.2 if y0 < 3 else y0 - 1.1), P.call(a, back, -0.2 if y0 < 3 else y0 - 1.1), P.call(a, back, yb + 0.4), P.call(a, o0, y0 + 0.75), conc.darkened(0.12))
		var far := 28.6 if tall else 20.4; var top := 14.9 if tall else 7.6
		_quad(st, P.call(a0, far, -0.2), P.call(a1, far, -0.2), P.call(a1, far, top + 4.2), P.call(a0, far, top + 4.2), Color(0.42, 0.47, 0.54))
		if tall: _quad(st, P.call(a0, 18.6, 5.0), P.call(a1, 18.6, 5.0), P.call(a1, 18.6, 8.4), P.call(a0, 18.6, 8.4), dark)
		var ro := 11.5 if not tall else 15.5; var ry := top + 5.4                 # roof with a trim edge
		_quad(st, P.call(a0, ro, ry), P.call(a1, ro, ry), P.call(a1, far + 1.0, ry - 1.2), P.call(a0, far + 1.0, ry - 1.2), Color(0.94, 0.95, 0.96))
		_quad(st, P.call(a0, ro, ry - 0.55), P.call(a1, ro, ry - 0.55), P.call(a1, ro, ry), P.call(a0, ro, ry), Color("ffd240") if tall else Color("1c7fa8"))
		for a in [lerpf(a0, a1, 0.12), lerpf(a0, a1, 0.88)]:
			var c: Vector3 = P.call(a, ro + 2.0, 0.0); var w := 0.16
			_quad(st, c + Vector3(-w, 0, 0), c + Vector3(w, 0, 0), c + Vector3(w, ry - 0.2, 0), c + Vector3(-w, ry - 0.2, 0), dark)
			_quad(st, c + Vector3(0, 0, -w), c + Vector3(0, 0, w), c + Vector3(0, ry - 0.2, w), c + Vector3(0, ry - 0.2, -w), dark)
	st.generate_normals()
	var m := StandardMaterial3D.new(); m.vertex_color_use_as_albedo = true; m.cull_mode = BaseMaterial3D.CULL_DISABLED; m.roughness = 0.95
	_mesh(st.commit(), m)
	# people: a body box, a head, and arms that go up when the crowd is excited
	var pm := SurfaceTool.new(); pm.begin(Mesh.PRIMITIVE_TRIANGLES)
	var body := Color(1, 1, 1, 0); var skin := Color(0, 0, 0, 0.5); var hair := Color(0, 0, 0, 0.7)
	_turned(pm, [Vector3(0.17, 0.34, 0.12), Vector3(0.19, 0.62, 0.13), Vector3(0.215, 0.82, 0.12), Vector3(0.07, 0.92, 0.06)], 0.0, body, 7)
	_turned(pm, [Vector3(0.05, 0.90, 0.05), Vector3(0.092, 0.99, 0.10), Vector3(0.098, 1.07, 0.11)], 0.02, skin, 7)
	_turned(pm, [Vector3(0.108, 1.06, 0.118), Vector3(0.095, 1.14, 0.105), Vector3(0.0, 1.18, 0.0)], 0.0, hair, 7)
	for s in [-1.0, 1.0]: _box(pm, Vector3(s * 0.235, 0.66, 0.06), Vector3(0.075, 0.38, 0.085), Color(0, 0, 0, 1.0))
	pm.generate_normals()
	crowd_mat = _shader("""
shader_type spatial;
render_mode specular_disabled, cull_disabled;
uniform float hype = 0.0;
varying vec3 tint;
void vertex() {
	float ph = INSTANCE_CUSTOM.r * 6.283; float keen = INSTANCE_CUSTOM.g;
	float up = clamp(hype * 1.5 - keen * 0.5, 0.0, 1.0);
	float jump = up * abs(sin(TIME * (5.0 + keen * 2.5) + ph));
	if (COLOR.a > 0.9) { VERTEX.y += up * (0.45 + 0.12 * sin(TIME * 9.0 + ph)); }
	VERTEX.y += jump * 0.22 + 0.012 * sin(TIME * 1.3 + ph);
	VERTEX.x += 0.02 * sin(TIME * 0.7 + ph);
	vec3 skin = mix(vec3(0.62, 0.42, 0.30), vec3(0.26, 0.15, 0.09), INSTANCE_CUSTOM.b);
	tint = COLOR.a < 0.25 ? COLOR.rgb : (COLOR.a > 0.6 && COLOR.a < 0.8 ? vec3(0.05, 0.04, 0.035) : skin);
}
void fragment() { ALBEDO = tint; ROUGHNESS = 1.0; }
""")
	# the shirt colour multiplies in through the instance colour, which only reaches the body box (white)
	var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.use_colors = true; mm.use_custom_data = true
	mm.mesh = pm.commit(); mm.instance_count = seats.size()
	crowd = mm
	var order := range(seats.size())                          # shuffled, so a thinner crowd is thin everywhere
	for i in range(order.size() - 1, 0, -1):
		var j := rng.randi_range(0, i); var k: int = order[i]; order[i] = order[j]; order[j] = k
	for i in seats.size():
		mm.set_instance_transform(i, seats[order[i]]); mm.set_instance_color(i, cols[order[i]].darkened(rng.randf() * 0.28))
		mm.set_instance_custom_data(i, Color(rng.randf(), rng.randf(), rng.randf(), 1))
	var mi := MultiMeshInstance3D.new(); mi.multimesh = mm; mi.material_override = crowd_mat; mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	add_child(mi)

## A shape turned round an upright axis: each ring is (half width, height, half depth).
func _turned(st: SurfaceTool, rings: Array, z: float, col: Color, n: int) -> void:
	for r in rings.size() - 1:
		var a: Vector3 = rings[r]; var b: Vector3 = rings[r + 1]
		for i in n:
			var t0 := TAU * i / n; var t1 := TAU * (i + 1) / n
			var p := Vector3(cos(t0) * a.x, a.y, sin(t0) * a.z + z); var q := Vector3(cos(t1) * a.x, a.y, sin(t1) * a.z + z)
			var u := Vector3(cos(t1) * b.x, b.y, sin(t1) * b.z + z); var v := Vector3(cos(t0) * b.x, b.y, sin(t0) * b.z + z)
			_quad(st, p, q, u, v, col)

func _box(st: SurfaceTool, c: Vector3, s: Vector3, col: Color) -> void:
	var h := s * 0.5
	for f in [[Vector3.RIGHT, Vector3.UP, Vector3.BACK], [Vector3.LEFT, Vector3.UP, Vector3.FORWARD], [Vector3.UP, Vector3.BACK, Vector3.RIGHT], [Vector3.BACK, Vector3.UP, Vector3.LEFT], [Vector3.FORWARD, Vector3.UP, Vector3.RIGHT]]:
		var n: Vector3 = f[0] * h; var u: Vector3 = f[1] * h; var v: Vector3 = f[2] * h
		_quad(st, c + n - u - v, c + n - u + v, c + n + u + v, c + n + u - v, col)

## Floodlight pylons and the pavilion clock.
func _sheds() -> void:
	var steel := Player.plain("steelw", Color(0.78, 0.82, 0.86), 0.6)
	var lamp := StandardMaterial3D.new(); lamp.albedo_color = Color(1, 1, 0.95); lamp.emission_enabled = true; lamp.emission = Color(1, 1, 0.92); lamp.emission_energy_multiplier = 0.7
	for a in [0.72, 2.42, 3.86, 5.56]:
		var p := Vector3(cos(a) * (RX + 34), 0, sin(a) * (RZ + 34))
		var c := CylinderMesh.new(); c.top_radius = 0.45; c.bottom_radius = 1.0; c.height = 44; c.radial_segments = 8; _mesh(c, steel, p + Vector3(0, 22, 0))
		var head := Node3D.new(); add_child(head); head.look_at_from_position(p + Vector3(0, 45, 0), Vector3(0, 8, 0))
		var b := BoxMesh.new(); b.size = Vector3(11, 7, 0.6); var n := _mesh(b, steel); n.reparent(head, false); n.position = Vector3.ZERO
		for x in 5:
			for y in 3:
				var l := SphereMesh.new(); l.radius = 0.8; l.height = 0.7; l.radial_segments = 10; l.rings = 4
				var q := _mesh(l, lamp); q.reparent(head, false); q.position = Vector3((x - 2) * 2.05, (y - 1) * 2.1, -0.35)

func _trees() -> void:
	var rng := RandomNumberGenerator.new(); rng.seed = 5
	for k in [1, 3, 4]:
		var path := "res://models/trees/CommonTree_%d.gltf" % k
		if not ResourceLoader.exists(path): continue
		var scene: Node3D = (load(path) as PackedScene).instantiate()
		var src: MeshInstance3D = scene.find_children("*", "MeshInstance3D", true, false)[0]
		var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.mesh = src.mesh; mm.instance_count = 46
		for i in 46:
			var a := rng.randf() * TAU; var o := rng.randf_range(38.0, 78.0); var s := rng.randf_range(1.7, 2.8)
			mm.set_instance_transform(i, Transform3D(Basis(Vector3.UP, rng.randf() * TAU).scaled(Vector3.ONE * s), Vector3(cos(a) * (RX + o), -0.3, sin(a) * (RZ + o))))
		var mi := MultiMeshInstance3D.new(); mi.multimesh = mm; mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(mi)
		scene.free()

func _stumps(z: float) -> Array:
	var wood := Player.plain("stump", Color("e9c46a"), 0.5); var out := []
	for x in [-0.09, 0.0, 0.09]:
		var piv := Node3D.new(); piv.position = Vector3(x, 0, z); add_child(piv)
		var c := CylinderMesh.new(); c.top_radius = 0.018; c.bottom_radius = 0.018; c.height = 0.72; c.radial_segments = 10
		var m := _mesh(c, wood, Vector3.ZERO, true); m.reparent(piv, false); m.position = Vector3(0, 0.36, 0)
		var band := CylinderMesh.new(); band.top_radius = 0.0186; band.bottom_radius = 0.0186; band.height = 0.09; band.radial_segments = 10
		var b := _mesh(band, Player.plain("stumpband", Color("1c7fa8"))); b.reparent(piv, false); b.position = Vector3(0, 0.56, 0)
		out.append({"n": piv, "home": piv.transform})
	for x in [-0.045, 0.045]:
		var c := CylinderMesh.new(); c.top_radius = 0.010; c.bottom_radius = 0.010; c.height = 0.095; c.radial_segments = 8
		var piv := Node3D.new(); add_child(piv); piv.position = Vector3(x, 0.728, z); piv.rotation.z = PI / 2
		var m := _mesh(c, wood, Vector3.ZERO, true); m.reparent(piv, false); m.position = Vector3.ZERO
		out.append({"n": piv, "home": piv.transform})
	return out

func break_wicket(end: String, push: Vector3, x: float) -> void:
	for i in stumps[end].size():
		var s: Dictionary = stumps[end][i]; var near := 1.0
		if i < 3: near = clampf(1.0 - absf((s["n"] as Node3D).position.x - x) / 0.16, 0.12, 1.0)
		var v := push * (0.16 if i < 3 else 0.22) * near + Vector3(randf_range(-0.6, 0.6), randf_range(1.6, 3.4) * near, 0)
		_flying.append({"s": s, "v": v, "w": Vector3(signf(push.z) * randf_range(4, 9) * near, randf_range(-3, 3), randf_range(-4, 4) * near), "peg": i < 3 and near < 0.5})

func reset_wickets() -> void:
	_flying.clear()
	for e in stumps:
		for s in stumps[e]: (s["n"] as Node3D).transform = s["home"]

func excite(v: float) -> void: _hype_goal = maxf(_hype_goal, v)

func _process(dt: float) -> void:
	_hype_goal = move_toward(_hype_goal, 0.0, dt * 0.28)
	hype = lerpf(hype, minf(_hype_goal, 1.0), 1.0 - exp(-dt * 5.0))
	crowd_mat.set_shader_parameter("hype", hype)
	for f in _flying:
		var n: Node3D = f["s"]["n"]
		if f["peg"]:                                                        # knocked back but still in the ground
			n.rotation.x = move_toward(n.rotation.x, signf(f["w"].x) * 0.28, dt * 3.0); continue
		f["v"].y -= 9.8 * dt
		n.position += f["v"] * dt
		if n.position.y < 0.02:
			n.position.y = 0.02; f["v"] *= Vector3(0.5, -0.3, 0.5); f["w"] *= 0.5
		n.rotation += f["w"] * dt
