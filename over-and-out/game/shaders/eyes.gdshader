shader_type spatial;
uniform vec3 iris : source_color = vec3(0.42, 0.25, 0.14);
void fragment() {
	float a = UV.x, w = fwidth(a) + 0.004; vec3 c = mix(iris * (0.6 + 3.0 * a), vec3(0.78, 0.75, 0.71), smoothstep(0.140 - w, 0.140 + w, a)); c = mix(vec3(0.004), c, smoothstep(0.055 - w, 0.055 + w, a));
	ALBEDO = c * COLOR.r; ROUGHNESS = 0.12; SPECULAR = 0.6;
}
