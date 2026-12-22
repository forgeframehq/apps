shader_type spatial;
render_mode cull_disabled;
// Every point of an item carries a palette number; the palette is this team's.
uniform vec3 pal[13] : source_color; uniform float rough[13];
void fragment() {
	int i = clamp(int(COLOR.g * 15.0 + 0.5), 0, 12); ALBEDO = pal[i] * COLOR.r; ROUGHNESS = rough[i]; METALLIC = i == 4 ? 0.7 : 0.0; SPECULAR = 0.42; AO = COLOR.r; AO_LIGHT_AFFECT = 0.1;
}
