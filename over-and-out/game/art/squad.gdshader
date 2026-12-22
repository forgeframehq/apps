shader_type spatial;
render_mode cull_disabled;
uniform sampler2D skin_tex : source_color, filter_linear_mipmap_anisotropic;
uniform sampler2D mask_tex : filter_linear_mipmap;
uniform sampler2D bump_tex : hint_normal, filter_linear_mipmap;
uniform vec3 main_c : source_color = vec3(0.1, 0.2, 0.5);
uniform vec3 trim_c : source_color = vec3(1.0, 0.8, 0.2);
uniform vec3 tone = vec3(1.0);
uniform float ref = 0.028;
uniform float bump = 1.0;
void fragment() {
	vec3 c = texture(skin_tex, UV).rgb;
	vec3 m = texture(mask_tex, UV).rgb;
	float l = dot(c, vec3(0.3, 0.5, 0.2));
	c = mix(c, main_c * clamp(0.18 + 0.62 * l / ref, 0.2, 1.05), m.r);
	c = mix(c, trim_c * clamp(0.4 + l * 1.7, 0.4, 1.25), m.g);
	c = mix(c, vec3(0.80, 0.79, 0.74) * clamp(0.55 + 0.45 * l / ref, 0.45, 1.12), smoothstep(0.495, 0.505, min(COLOR.r, min(COLOR.g, COLOR.b))));
	c = mix(c, mix(trim_c, vec3(0.8), 0.15) * clamp(0.5 + 0.5 * l / ref, 0.4, 1.15), 1.0 - COLOR.a);
	c = mix(c, c * tone, m.b * (1.0 - m.r) * (1.0 - m.g) * COLOR.a);
	ALBEDO = c;
	ROUGHNESS = mix(0.88, 0.6, m.b);
	SPECULAR = 0.3;
	NORMAL_MAP = texture(bump_tex, UV).rgb; NORMAL_MAP_DEPTH = bump;
	RIM = 0.18; RIM_TINT = 0.7;
}
