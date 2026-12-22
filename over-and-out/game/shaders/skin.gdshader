shader_type spatial;
// The map holds what every skin has: light and dark, redness, brows and scalp hair, beard. Tone, hair colour and beard are this player's.
uniform sampler2D map : filter_linear_mipmap_anisotropic; uniform vec3 tone : source_color; uniform vec3 hair : source_color; uniform float beard = 0.4;
void vertex() { VERTEX -= NORMAL * (1.0 - COLOR.a) * 0.035; }      // what is under another garment is drawn in, so it never pokes through
void fragment() {
	vec4 m = texture(map, UV); vec3 c = tone * (m.r / 0.8); c = mix(c, c * vec3(1.10, 0.82, 0.78), m.g);
	c = mix(c, hair, clamp(max(m.b * 0.94, m.a * beard), 0.0, 1.0)); ALBEDO = c * mix(vec3(1.0), vec3(1.0, 0.93, 0.90), 1.0 - COLOR.r) * COLOR.r;
	ROUGHNESS = 0.52 + 0.2 * m.b; SPECULAR = 0.38; RIM = 0.25; RIM_TINT = 0.8; AO = COLOR.r; AO_LIGHT_AFFECT = 0.1;
}
