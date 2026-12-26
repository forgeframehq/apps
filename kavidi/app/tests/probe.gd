extends Control
## The tray drawn several ways side by side, to see which of them a given phone can draw.

func _ready() -> void:
	var bg := ColorRect.new()
	bg.color = Color(0.2, 0.3, 0.5)
	bg.size = Vector2(3000, 4000)
	add_child(bg)
	var kinds := ["as built", "no msaa", "no sky", "opaque", "opaque no msaa", "no msaa no sky", "unshaded no msaa", "no msaa + box"]
	for i in kinds.size():
		var s := Shells.new()
		add_child(s)
		s.scale = Vector2(0.48, 0.48)
		s.position = Vector2(10 + (i % 2) * 535, 40 + (i / 2) * 440)
		var l := Label.new()
		l.text = kinds[i]
		l.add_theme_font_size_override("font_size", 40)
		l.position = s.position
		add_child(l)
		var k: String = kinds[i]
		if "no msaa" in k: s._view.msaa_3d = Viewport.MSAA_DISABLED
		if "opaque" in k: s._view.transparent_bg = false
		if "no sky" in k:
			for c in s._view.get_children():
				if c is WorldEnvironment:
					c.environment.sky = null
					c.environment.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
					c.environment.ambient_light_color = Color("e8c8a0")
					c.environment.reflected_light_source = Environment.REFLECTION_SOURCE_DISABLED
		if "unshaded" in k:
			for m in s._mats: m.shading_mode = BaseMaterial3D.SHADING_MODE_UNSHADED
		if "box" in k:
			var b := MeshInstance3D.new()
			b.mesh = BoxMesh.new()
			b.position = Vector3(0, 1, 0)
			s._view.add_child(b)
	await get_tree().create_timer(3).timeout
	for s in get_children():
		if s is Shells:
			var im: Image = s._view.get_texture().get_image()
			print("PROBE ", s._view.size, " msaa ", s._view.msaa_3d, " px ", im.get_pixel(int(im.get_width() * 0.5), im.get_height() - 100), " used ", im.get_used_rect())
	print("PROBE compat ", RenderingServer.get_video_adapter_name(), " ", RenderingServer.get_video_adapter_api_version())
