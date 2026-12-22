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
	e.ambient_light_color = Color(0.74, 0.79, 0.90); e.ambient_light_energy = 0.47
	e.tonemap_mode = Environment.TONE_MAPPER_FILMIC; e.tonemap_white = 1.6
	e.adjustment_enabled = true; e.adjustment_contrast = 1.05; e.adjustment_saturation = 0.92
	e.fog_enabled = true; e.fog_light_color = Color(0.68, 0.79, 0.92); e.fog_density = 0.00022; e.fog_sky_affect = 0.0
	var w := WorldEnvironment.new(); w.environment = e; add_child(w)
	sun = DirectionalLight3D.new()
	sun.light_color = Color(1.0, 0.915, 0.78); sun.light_energy = 1.12
	add_child(sun); sun.look_at_from_position(Vector3(-44, 40, -26), Vector3.ZERO)
	sun.shadow_enabled = true; sun.directional_shadow_mode = DirectionalLight3D.SHADOW_PARALLEL_2_SPLITS
	sun.directional_shadow_max_distance = 95.0; sun.directional_shadow_split_1 = 0.34
	sun.shadow_bias = 0.04; sun.shadow_normal_bias = 1.2; sun.shadow_opacity = 0.80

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
uniform sampler2D blades : source_color, repeat_enable, filter_linear_mipmap_anisotropic;
uniform sampler2D clay_tex : source_color, repeat_enable, filter_linear_mipmap_anisotropic;
varying vec3 w;
void vertex() { w = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz; }
void fragment() {
	vec2 p = w.xz;
	float big = texture(grain, p * 0.013).r, mid = texture(grain, p * 0.11).r, fine = texture(grain, p * 0.9).r;
	vec3 g1 = texture(blades, p * 0.95).rgb, g2 = texture(blades, p.yx * 0.27 + 0.37).rgb;
	vec3 c = mix(g1, g2, 0.42) * vec3(0.70, 0.84, 0.78);
	float stripe = smoothstep(-0.25, 0.25, sin(p.y * 0.62));                    // mown across the pitch, soft edges
	float inner = length(vec2(p.x, max(abs(p.y) - 9.0, 0.0)));
	c *= mix(0.90, 1.09, stripe) * (0.80 + 0.22 * big + 0.24 * mid);
	c = mix(c, c * vec3(1.10, 1.03, 0.92), smoothstep(27.6, 27.2, inner));      // shorter grass inside the ring
	c = mix(c, vec3(0.36, 0.33, 0.15) * (0.7 + 0.6 * fine), 0.30 * smoothstep(0.55, 0.85, big));      // dry patches
	float sq = max(abs(p.x) - 13.0, abs(p.y) - 11.4);                           // the square, with neighbouring strips
	c = mix(c, mix(c, vec3(0.40, 0.36, 0.18), 0.22 + 0.10 * sin(p.x * 2.05)), smoothstep(0.3, -0.3, sq));
	float pit = max(abs(p.x) - 1.60, abs(p.y) - 12.2) + (fine - 0.5) * 0.30 + (mid - 0.5) * 0.22;
	vec3 clay = mix(texture(clay_tex, p * 0.50).rgb, texture(clay_tex, p.yx * 0.19 + 0.21).rgb, 0.40);
	clay *= vec3(0.74, 0.70, 0.67) * (0.84 + 0.30 * mid) * mix(1.0, 0.94 + 0.12 * fine, 0.8);
	float worn = exp(-pow((abs(p.y) - 7.9) / 1.5, 2.0)) * exp(-pow((abs(p.x) - 0.42) / 0.42, 2.0)) * smoothstep(0.30, 0.70, mid);      // scuffed by boots
	clay = mix(clay, clay * vec3(0.70, 0.64, 0.58), worn * 0.75);
	clay = mix(clay, clay * vec3(0.80, 0.90, 0.66), 0.45 * smoothstep(0.50, 0.80, big + 0.2 * mid) + 0.25 * smoothstep(1.0, 1.6, abs(p.x)));
	c = mix(c, clay, smoothstep(0.10, -0.14, pit));
	float rope = length(p / vec2(64.0, 69.0));
	c = mix(c, c * vec3(0.72, 0.78, 0.74), smoothstep(1.0, 1.02, rope));
	ALBEDO = c; ROUGHNESS = 1.0;
}""")
	m.set_shader_parameter("grain", load("res://art/grain.png")); m.set_shader_parameter("blades", load("res://art/grass.jpg")); m.set_shader_parameter("clay_tex", load("res://art/clay.jpg"))
	var pl := PlaneMesh.new(); pl.size = Vector2(210, 210); _mesh(pl, m)
	var far := StandardMaterial3D.new(); far.albedo_color = Color(0.16, 0.27, 0.10); far.roughness = 1.0
	var ring := PlaneMesh.new(); ring.size = Vector2(900, 900); _mesh(ring, far, Vector3(0, -0.25, 0))

func _pitch_marks() -> void:
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	for s in [-1.0, 1.0]:
		_flat(st, Vector2(-1.32, s * STUMP_Z), Vector2(1.32, s * STUMP_Z))
		_flat(st, Vector2(-1.83, s * CREASE_Z), Vector2(1.83, s * CREASE_Z))
		for x in [-1.32, 1.32]: _flat(st, Vector2(x, s * (CREASE_Z - 0.02)), Vector2(x, s * 11.2))
		pass
	st.generate_normals()
	var m := StandardMaterial3D.new(); m.vertex_color_use_as_albedo = true; m.roughness = 1.0; m.cull_mode = BaseMaterial3D.CULL_DISABLED
	_mesh(st.commit(), m, Vector3(0, 0.012, 0))
	var dot := SurfaceTool.new(); dot.begin(Mesh.PRIMITIVE_TRIANGLES)       # fielding ring discs
	for i in 44:
		var a := TAU * i / 44.0; var c := Vector2(cos(a) * 27.4, sin(a) * 27.4); c.y += signf(c.y) * 9.0
		_flat(dot, c - Vector2(0.09, 0), c + Vector2(0.09, 0), 0.18)
	dot.generate_normals(); _mesh(dot.commit(), m, Vector3(0, 0.014, 0))

func _flat(st: SurfaceTool, a: Vector2, b: Vector2, wide := 0.055, c := Color(0.90, 0.88, 0.84)) -> void:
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
		if false: continue                    # gap for the sight screens
		var row := float((i / 2 * 5) % 8) / 8.0; var h := Vector3(0, 1.0, 0)
		var u0 := 0.0 if i % 2 == 0 else 0.5
		var pts := [[p, u0, 1.0], [q, u0 + 0.5, 1.0], [q + h, u0 + 0.5, 0.0], [p + h, u0, 0.0]]
		var nn := -Vector3(cos((a + b) * 0.5), 0, sin((a + b) * 0.5))
		for j in [0, 1, 2, 0, 2, 3]:
			st.set_normal(nn); st.set_uv(Vector2(pts[j][1], row + pts[j][2] / 8.0)); st.add_vertex(pts[j][0])
	var m := StandardMaterial3D.new(); m.albedo_texture = load("res://art/boards.png"); m.cull_mode = BaseMaterial3D.CULL_DISABLED
	m.emission_enabled = true; m.emission_texture = m.albedo_texture; m.emission_energy_multiplier = 0.10; m.roughness = 0.6
	_mesh(st.commit(), m)
	for s in [-1.0, 1.0]:                                                    # sight screens, dark for a white ball
		var b := BoxMesh.new(); b.size = Vector3(27, 5.6, 0.3)
		var w := StandardMaterial3D.new(); w.albedo_color = Color(0.006, 0.007, 0.010); w.specular_mode = BaseMaterial3D.SPECULAR_DISABLED; w.roughness = 1.0
		_mesh(b, w, Vector3(0, 3.3, s * (RZ + 7.2)))
		for x in [-5.0, 5.0]:
			var l := BoxMesh.new(); l.size = Vector3(0.25, 1.2, 0.25); _mesh(l, Player.plain("dark", Color("2a3440")), Vector3(x, 0.4, s * (RZ + 6.0)))

func _quad(st: SurfaceTool, a: Vector3, b: Vector3, c: Vector3, d: Vector3, col: Color) -> void:
	st.set_color(col)
	for v in [a, b, c, a, c, d]: st.add_vertex(v)

## A bowl of raked seating: a long lower tier, a gap with a fascia, an upper tier, and a dark roof. The people are
## painted strips, four metres of a row each (tools: dev/crowd.gd), so a full house costs two triangles per strip.
func _stands() -> void:
	var st := SurfaceTool.new(); st.begin(Mesh.PRIMITIVE_TRIANGLES)
	var at: Array[Transform3D] = []; var data: Array[Color] = []
	var rng := RandomNumberGenerator.new(); rng.seed = 21
	var P := func(a: float, out: float, y: float) -> Vector3: return Vector3(cos(a) * (RX + out), y, sin(a) * (RZ + out))
	var N := 120; var conc := Color(0.045, 0.05, 0.06); var deep := Color(0.035, 0.040, 0.050)
	for i in N:
		var a0 := TAU * i / N; var a1 := TAU * (i + 1) / N; var am := (a0 + a1) * 0.5
		var screen := absf(cos(am)) < 0.215                                    # nobody sits behind the sight screens
		var aisle := i % 10 == 0; var face := atan2(-cos(am), -sin(am))
		for t: Array in [[8.0, 1.15, 17, 0.50], [22.5, 11.6, 13, 0.62]]:
			var o0: float = t[0]; var y0: float = t[1]; var rows: int = t[2]; var up: float = t[3]; var back := o0 + 0.4 + rows * 0.85
			_quad(st, P.call(a0, o0, -0.2 if y0 < 3.0 else y0 - 1.2), P.call(a1, o0, -0.2 if y0 < 3.0 else y0 - 1.2), P.call(a1, o0, y0 + 0.5), P.call(a0, o0, y0 + 0.5), Color(0.055, 0.065, 0.085) if y0 > 3.0 else conc)
			_quad(st, P.call(a0, o0 + 0.4, y0), P.call(a1, o0 + 0.4, y0), P.call(a1, back, y0 + rows * up), P.call(a0, back, y0 + rows * up), Color(0.20, 0.21, 0.23) if aisle else Color(0.045, 0.075, 0.125))
			if aisle or (screen and y0 < 3.0): continue
			for r in rows:
				var o := o0 + 0.75 + r * 0.85; var y := y0 + r * up
				var wide: float = (P.call(a0, o, y) as Vector3).distance_to(P.call(a1, o, y))
				at.append(Transform3D(Basis(Vector3.UP, face).scaled_local(Vector3(wide / 4.0 * 1.02, 1.0, 1.0)), P.call(am, o, y + rng.randf_range(-0.03, 0.03))))
				var shade := lerpf(1.0, 0.52, r / float(rows)) * (0.86 if y0 > 3.0 else 1.0)          # deeper under the roof, darker
				data.append(Color(rng.randi() % 30 / 30.0 + 0.001, rng.randf(), rng.randf(), shade * rng.randf_range(0.90, 1.06)))
		_quad(st, P.call(a0, 22.9, 9.4), P.call(a1, 22.9, 9.4), P.call(a1, 22.9, 11.8), P.call(a0, 22.9, 11.8), deep)
		_quad(st, P.call(a0, 34.2, 0.0), P.call(a1, 34.2, 0.0), P.call(a1, 34.2, 25.0), P.call(a0, 34.2, 25.0), deep)
		_quad(st, P.call(a0, 17.5, 23.4), P.call(a1, 17.5, 23.4), P.call(a1, 36.0, 25.6), P.call(a0, 36.0, 25.6), Color(0.10, 0.11, 0.13))      # roof, seen from below
		_quad(st, P.call(a0, 17.5, 23.4), P.call(a1, 17.5, 23.4), P.call(a1, 17.5, 24.2), P.call(a0, 17.5, 24.2), Color(0.55, 0.58, 0.62))
		if i % 5 == 0:
			var c: Vector3 = P.call(a0, 21.5, 0.0); var w := 0.16
			_quad(st, c + Vector3(-w, 9, 0), c + Vector3(w, 9, 0), c + Vector3(w, 24, 0), c + Vector3(-w, 24, 0), Color(0.16, 0.17, 0.19)); _quad(st, c + Vector3(0, 9, -w), c + Vector3(0, 9, w), c + Vector3(0, 24, w), c + Vector3(0, 24, -w), Color(0.16, 0.17, 0.19))
	st.generate_normals()
	var m := StandardMaterial3D.new(); m.vertex_color_use_as_albedo = true; m.cull_mode = BaseMaterial3D.CULL_DISABLED; m.roughness = 0.95
	_mesh(st.commit(), m)
	var tall := 4.0 * 102.0 / 341.0
	var q := QuadMesh.new(); q.size = Vector2(4.0, tall); q.center_offset = Vector3(0, tall / 2 - 0.30, 0)
	crowd_mat = _shader("""
shader_type spatial;
render_mode unshaded, cull_disabled;
uniform sampler2D people : source_color, filter_linear_mipmap_anisotropic;
uniform vec3 light : source_color = vec3(0.98, 0.90, 0.82);
uniform float hype = 0.0;
varying flat vec4 who;
void vertex() {
	who = INSTANCE_CUSTOM;
	float up = clamp(hype * 1.6 - who.g * 0.6, 0.0, 1.0);
	VERTEX.y += up * abs(sin(TIME * (5.0 + who.b * 2.5) + who.g * 6.283 + UV.x * 7.0)) * 0.24 + 0.010 * sin(TIME * 1.3 + who.g * 6.283);
	float cell = floor(who.r * 30.0); float flip = step(0.5, who.b);
	UV = vec2((mod(cell, 3.0) + mix(UV.x, 1.0 - UV.x, flip)) * 341.0 / 1024.0, (floor(cell / 3.0) + UV.y * 0.985 + 0.006) * 102.0 / 1024.0);
}
void fragment() {
	vec4 c = texture(people, UV);
	vec3 k = mix(vec3(dot(c.rgb, vec3(0.3, 0.55, 0.15))), c.rgb, 0.72) * 0.86 + 0.018;      // softened, as if seen through warm air
	ALBEDO = k * light * who.a; ALPHA = c.a; ALPHA_SCISSOR_THRESHOLD = 0.42;
}
""")
	crowd_mat.set_shader_parameter("people", load("res://art/crowd.png"))
	var mm := MultiMesh.new(); mm.transform_format = MultiMesh.TRANSFORM_3D; mm.use_custom_data = true; mm.mesh = q; mm.instance_count = at.size(); crowd = mm
	for i in at.size(): mm.set_instance_transform(i, at[i]); mm.set_instance_custom_data(i, data[i])
	var mi := MultiMeshInstance3D.new(); mi.multimesh = mm; mi.material_override = crowd_mat; mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(mi)

## Floodlight pylons and the pavilion clock.
func _sheds() -> void:
	var steel := Player.plain("steelw", Color(0.78, 0.82, 0.86), 0.6)
	var lamp := StandardMaterial3D.new(); lamp.albedo_color = Color(1, 1, 0.95); lamp.emission_enabled = true; lamp.emission = Color(1, 1, 0.92); lamp.emission_energy_multiplier = 0.7
	for a in [0.72, 2.42, 3.86, 5.56]:
		var p := Vector3(cos(a) * (RX + 40), 0, sin(a) * (RZ + 40))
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
			var a := rng.randf() * TAU; var o := rng.randf_range(46.0, 82.0); var s := rng.randf_range(1.7, 2.8)
			mm.set_instance_transform(i, Transform3D(Basis(Vector3.UP, rng.randf() * TAU).scaled(Vector3.ONE * s), Vector3(cos(a) * (RX + o), -0.3, sin(a) * (RZ + o))))
		var mi := MultiMeshInstance3D.new(); mi.multimesh = mm; mi.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF; add_child(mi)
		scene.free()

func _stumps(z: float) -> Array:
	var wood := Player.plain("stump", Color("1d2a4a"), 0.45); var out := []
	for x in [-0.09, 0.0, 0.09]:
		var piv := Node3D.new(); piv.position = Vector3(x, 0, z); add_child(piv)
		var c := CylinderMesh.new(); c.top_radius = 0.018; c.bottom_radius = 0.018; c.height = 0.72; c.radial_segments = 10
		var m := _mesh(c, wood, Vector3.ZERO, true); m.reparent(piv, false); m.position = Vector3(0, 0.36, 0)
		var band := CylinderMesh.new(); band.top_radius = 0.0186; band.bottom_radius = 0.0186; band.height = 0.09; band.radial_segments = 10
		var b := _mesh(band, Player.plain("stumpband", Color("f6c945"))); b.reparent(piv, false); b.position = Vector3(0, 0.56, 0)
		out.append({"n": piv, "home": piv.transform})
	for x in [-0.045, 0.045]:
		var c := CylinderMesh.new(); c.top_radius = 0.010; c.bottom_radius = 0.010; c.height = 0.095; c.radial_segments = 8
		var piv := Node3D.new(); add_child(piv); piv.position = Vector3(x, 0.728, z); piv.rotation.z = PI / 2
		var m := _mesh(c, Player.plain("bail", Color("e8742c"), 0.5), Vector3.ZERO, true); m.reparent(piv, false); m.position = Vector3.ZERO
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
