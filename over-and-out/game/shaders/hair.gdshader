shader_type spatial;
uniform vec3 hair : source_color;
void fragment() { ALBEDO = hair * (0.35 + 1.1 * COLOR.r); ROUGHNESS = 0.62; SPECULAR = 0.45; RIM = 0.3; RIM_TINT = 0.6; }
