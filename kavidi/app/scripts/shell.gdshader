shader_type spatial;
// The cowries' own light: two lamps, a warm sky and a polish, all worked out here. The engine's lights and
// sky came out black on some phones' graphics; this needs nothing but the two pictures.
render_mode unshaded;

uniform sampler2D skin : source_color, filter_linear_mipmap;
uniform sampler2D dull : filter_linear_mipmap;      // white where nothing shines (inside the mouth)
uniform float gold = 0.0;

varying vec3 at;
varying vec3 facing;

void vertex() {
	at = (MODEL_MATRIX * vec4(VERTEX, 1.0)).xyz;
	facing = mat3(MODEL_MATRIX) * NORMAL;
}

vec3 sky(vec3 d) {
	vec3 low = mix(vec3(0.42, 0.13, 0.04), vec3(0.16, 0.04, 0.01), clamp(-d.y, 0.0, 1.0));
	return mix(low, mix(vec3(0.80, 0.42, 0.18), vec3(1.0, 0.88, 0.70), clamp(d.y, 0.0, 1.0)), smoothstep(-0.15, 0.25, d.y));
}

void fragment() {
	vec3 n = normalize(facing);
	vec3 v = normalize(CAMERA_POSITION_WORLD - at);
	vec3 key = normalize(vec3(-0.42, 0.80, -0.40));
	vec3 fill = normalize(vec3(0.62, 0.55, 0.50));
	vec3 base = texture(skin, UV).rgb;
	float shine = 1.0 - smoothstep(0.3, 0.9, texture(dull, UV).r);
	vec3 light = vec3(0.20, 0.17, 0.13) + sky(n) * 0.52 + vec3(1.0, 0.90, 0.74) * max(dot(n, key), 0.0) * 0.80
		+ vec3(1.0, 0.66, 0.38) * max(dot(n, fill), 0.0) * 0.16;
	vec3 r = reflect(-v, n);
	float rim = 0.04 + 0.30 * pow(1.0 - max(dot(n, v), 0.0), 4.0);
	float spot = pow(max(dot(r, key), 0.0), 60.0) * 0.75 + pow(max(dot(r, key), 0.0), 9.0) * 0.07;
	ALBEDO = base * light + shine * (sky(r) * rim + vec3(1.0, 0.93, 0.80) * spot) + vec3(1.0, 0.45, 0.02) * gold;
}
