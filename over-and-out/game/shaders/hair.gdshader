shader_type spatial;
uniform vec3 hair : source_color;
float speck(vec2 p) { return fract(sin(dot(floor(p), vec2(127.1, 311.7))) * 43758.5453); }
void fragment() {
	// COLOR.b runs from 0 at the hairline to 1 inside: the edge thins out hair by hair over the shaded scalp underneath
	if (COLOR.b < 0.62 && COLOR.b < 0.10 + 0.52 * speck(UV * vec2(1500.0, 700.0))) discard;
	ALBEDO = hair * (0.35 + 1.1 * COLOR.r); ROUGHNESS = 0.62; SPECULAR = 0.45; RIM = 0.3; RIM_TINT = 0.6;
}
