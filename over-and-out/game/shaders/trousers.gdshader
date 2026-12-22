shader_type spatial;
render_mode cull_disabled;
// UV2: metres round from the outer seam, metres up from the hem.
uniform vec3 base : source_color; uniform vec3 trim : source_color; uniform float stripes = 1.0;
float band(float x, float a, float b) { float w = fwidth(x) * 0.7 + 1e-5; return smoothstep(a - w, a + w, x) * (1.0 - smoothstep(b - w, b + w, x)); }
void vertex() { VERTEX -= NORMAL * (1.0 - COLOR.a) * 0.022; }      // what is under another garment is drawn in, so it never pokes through
void fragment() {
	float x = abs(UV2.x); vec3 c = mix(base, trim, stripes * band(x, -1.0, 0.013));
	ALBEDO = c * COLOR.r; ROUGHNESS = 0.82; SPECULAR = 0.28; RIM = 0.20; RIM_TINT = 0.7; AO = COLOR.r; AO_LIGHT_AFFECT = 0.15;
}
