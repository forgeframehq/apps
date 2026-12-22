shader_type spatial;
render_mode cull_disabled;
// UV: metres across and up the flat cloth (front around u = 0, back around u = 2, collar at 4). UV2: metres from the sleeve hem, metres from the side seam.
uniform vec3 base : source_color; uniform vec3 side : source_color; uniform vec3 trim : source_color; uniform vec3 collar : source_color; uniform vec3 ink : source_color; uniform vec3 outline : source_color;
uniform sampler2D print : filter_linear_mipmap_anisotropic, repeat_disable, hint_default_black;
uniform float mirror = 1.0;                                  // -1 for a left-hander, whose body is the mirror image: lettering is turned back
float band(float x, float a, float b) { float w = fwidth(x) * 0.7 + 1e-5; return smoothstep(a - w, a + w, x) * (1.0 - smoothstep(b - w, b + w, x)); }
void fragment() {
	float u = UV.x, v = 1.0 - UV.y, hem = UV2.x, seam = 1.0 - UV2.y; vec3 c = base;
	if (u > 3.0) c = collar;
	else {
		float body = step(0.29, hem), panel = 0.034 + 0.030 * smoothstep(1.25, 0.90, v) - 0.5 * smoothstep(1.27, 1.33, v);
		c = mix(c, side, body * band(seam, -1.0, panel)); c = mix(c, trim, body * band(seam, panel, panel + 0.006));
		c = mix(c, trim, max(band(hem, -1.0, 0.017), band(hem, 0.023, 0.028)));
		vec2 q = vec2((u - (u > 1.0 ? 2.0 : 0.0)) * mirror / 0.36 + 0.5, (1.47 - v) / 0.36);
		if (body > 0.5 && q.x > 0.0 && q.x < 1.0 && q.y > 0.0 && q.y < 1.0) { vec2 t = texture(print, vec2(q.x * 0.5 + (u > 1.0 ? 0.5 : 0.0), q.y)).rg; c = mix(mix(c, outline, t.g), ink, t.r); }
	}
	ALBEDO = c * COLOR.r; ROUGHNESS = 0.80; SPECULAR = 0.30; RIM = 0.22; RIM_TINT = 0.7; AO = COLOR.r; AO_LIGHT_AFFECT = 0.15;
}
