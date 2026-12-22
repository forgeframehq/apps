class_name Cricketer
## Puts a cricketer together from parts: one shared skeleton, a body, clothes, and each piece of gear as its own item. How a player looks is a
## short list of settings (a "look"), so a new player or a new team is a few numbers and colours, never a new model.

const MODEL := {"near": "res://models/cricketer.glb", "far": "res://models/cricketer_far.glb"}      # the same player with fewer triangles for everyone but the batter
## Palette numbers used by the gear, in the order the models use them.
enum { MAIN, TRIM, PAD, STRAP, STEEL, DARK, GLOVE, PALM, SHOE, SOLE, ACCENT, GRIP, CAP }
const ROUGH := [0.34, 0.45, 0.50, 0.62, 0.30, 0.75, 0.58, 0.80, 0.48, 0.70, 0.45, 0.85, 0.80]
const TONES := [Color("f0c3a2"), Color("d9a27c"), Color("b67d56"), Color("8f5c3c"), Color("673f29"), Color("472a1c")]
const LOOK := {
	"height": 1.0, "heavy": 0.0, "lean": 0.0, "face": "", "tone": 2, "hair": "crop", "hair_colour": Color("15100d"), "beard": 0.45, "left": false,
	"wear": ["Shoes"], "name": "", "number": 0, "word": "",
	"shirt": Color.WHITE, "side": Color.WHITE, "trim": Color.BLACK, "trousers": Color.WHITE, "stripe": 1.0, "ink": Color.WHITE,
	"gear": Color("16305c"), "gear_trim": Color("f6c945"), "pads": Color.WHITE, "gloves": Color("e9e8e2"), "shoe_mark": Color("16305c"), "cap": Color("16305c")}
static var _scenes := {}
static var _shaders := {}

static func shader(n: String) -> ShaderMaterial:
	if not _shaders.has(n): _shaders[n] = load("res://shaders/%s.gdshader" % n)
	var m := ShaderMaterial.new(); m.shader = _shaders[n]; return m

## Returns the dressed body; its skeleton is the shared one, so any movement made for one player works on all of them.
static func build(settings: Dictionary, size := "near") -> Node3D:
	var k := LOOK.duplicate(); k.merge(settings, true)
	if not _scenes.has(size): _scenes[size] = load(MODEL[size])
	var body: Node3D = _scenes[size].instantiate(); var h: float = k["height"]; var side := -1.0 if k["left"] else 1.0
	body.scale = Vector3(side * h, h, h)
	var show := ["Body", "Eyes", "Shirt", "Trousers"]; show.append_array(k["wear"])
	if not ("BatGloves" in show or "KeeperGloves" in show): show.append("Hands")
	if k["hair"] != "" and not ("Helmet" in show): show.append("Hair_" + (k["hair"] if not ("Cap" in show or "Hat" in show) else "crop"))
	elif k["hair"] != "": show.append("Hair_crop")
	if k.has("only"): show = k["only"]                         # an item by itself, for looking at
	var gear := shader("gear"); var pal := PackedColorArray(); pal.resize(13); var steel := Color("8d939c")
	for p in [[MAIN, k["gear"]], [TRIM, k["gear_trim"]], [PAD, k["pads"]], [STRAP, Color("e4e4e0")], [STEEL, steel], [DARK, Color("17181c")], [GLOVE, k["gloves"]], [PALM, Color("cfc4ae")],
			[SHOE, Color("eceded")], [SOLE, Color("c9ccd0")], [ACCENT, k["shoe_mark"]], [GRIP, k["gear_trim"]], [CAP, k["cap"]]]: pal[p[0]] = p[1]
	gear.set_shader_parameter("pal", pal); gear.set_shader_parameter("rough", PackedFloat32Array(ROUGH))
	for m: MeshInstance3D in body.find_children("*", "MeshInstance3D", true, false):
		var n := String(m.name)
		if not (n in show): m.free(); continue
		for s in ["heavy", "lean"]:
			var i := m.find_blend_shape_by_name(s)
			if i >= 0 and k[s] > 0.0: m.set_blend_shape_value(i, k[s])
		if "Pads" in show and m.find_blend_shape_by_name("strapped") >= 0: m.set_blend_shape_value(m.find_blend_shape_by_name("strapped"), 1.0)
		if k["face"] != "":
			var i := m.find_blend_shape_by_name("face_" + k["face"])
			if i >= 0: m.set_blend_shape_value(i, 1.0)
		var mat := gear
		match n:
			"Body", "Hands":
				mat = shader("skin"); mat.set_shader_parameter("map", load("res://art/skin.png")); mat.set_shader_parameter("tone", TONES[k["tone"]]); mat.set_shader_parameter("hair", k["hair_colour"]); mat.set_shader_parameter("beard", k["beard"])
			"Eyes": mat = shader("eyes"); m.visibility_range_end = 25.0; m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
			"Hair_crop", "Hair_top": mat = shader("hair"); mat.set_shader_parameter("hair", k["hair_colour"])
			"Shirt":
				mat = shader("shirt"); mat.set_shader_parameter("mirror", side); mat.set_shader_parameter("print", lettering(k["name"], k["number"], k["word"]))
				for c in [["base", "shirt"], ["side", "side"], ["trim", "trim"], ["collar", "side"], ["ink", "ink"], ["outline", "side"]]: mat.set_shader_parameter(c[0], k[c[1]])
			"Trousers": mat = shader("trousers"); mat.set_shader_parameter("base", k["trousers"]); mat.set_shader_parameter("trim", k["trim"]); mat.set_shader_parameter("stripes", k["stripe"])
		for i in m.mesh.get_surface_count(): m.set_surface_override_material(i, mat)
	if size == "near":      # always the full shapes: the simplified ones make the stripes ragged
		for m: MeshInstance3D in body.find_children("*", "MeshInstance3D", true, false): m.lod_bias = 6.0 if m.name in [&"Shirt", &"Trousers"] else 1.5
	if size == "near" and not k.has("only"): _light_shadow(body, settings)
	return body

static var _thin: StandardMaterial3D; static var _thin_skin: StandardMaterial3D        # one for everybody, kept for good: freed with a player it takes the renderer down
## The near player's shadow is thrown by the far player's shapes, worn invisibly on the same bones: it looks the same for a tenth of the work.
static func _light_shadow(body: Node3D, settings: Dictionary) -> void:
	var sk: Skeleton3D = body.find_children("*", "Skeleton3D", true, false)[0]
	for m: MeshInstance3D in sk.find_children("*", "MeshInstance3D", true, false): m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	var far := build(settings, "far")
	if _thin == null: _thin = StandardMaterial3D.new(); _thin.grow = true; _thin.grow_amount = -0.022; _thin_skin = _thin.duplicate(); _thin_skin.grow_amount = -0.007      # a touch inside the real one, or it shades it in patches
	for m: MeshInstance3D in far.find_children("*", "MeshInstance3D", true, false):
		if m.name != "Eyes":
			var part := String(m.name); m.name = "Shadow" + part; m.owner = null; m.reparent(sk, false); m.skeleton = NodePath(".."); m.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_SHADOWS_ONLY
			if part in ["Shirt", "Trousers", "Body", "Pads"]:
				for i in m.mesh.get_surface_count(): m.set_surface_override_material(i, _thin if part != "Body" else _thin_skin)
	far.free()

## Name and number, set from ready-drawn letters into one small picture: the front in the left half, the back in the right. 512 pixels to 36 cm.
static func lettering(who: String, number: int, word: String) -> ImageTexture:
	var src := (load("res://art/letters.png") as Texture2D).get_image()
	if src.is_compressed(): src.decompress()
	src.convert(Image.FORMAT_RGB8); var out := Image.create_empty(1024, 512, false, Image.FORMAT_RGB8)
	_letters(out, src, who, "_", 768, 14, 6); _letters(out, src, str(number) if number > 0 else "", "", 768, 112, -6); _letters(out, src, word, "_", 256, 170, 6)
	out.convert(Image.FORMAT_RG8); out.generate_mipmaps(); return ImageTexture.create_from_image(out)
static func _letters(out: Image, src: Image, text: String, kind: String, mid: int, y: int, gap: int) -> void:
	var w := -gap
	for c in text.to_upper(): w += (Letters.AT[c + kind][2] + gap) if Letters.AT.has(c + kind) else 30
	var x := mid - w / 2
	for c in text.to_upper():
		if not Letters.AT.has(c + kind): x += 30; continue
		var a: Array = Letters.AT[c + kind]; out.blit_rect(src, Rect2i(a[0], a[1], a[2], a[3]), Vector2i(x, y)); x += a[2] + gap
