#version 450
// The port's own layer (jsp_overlay pages, FPS / KO stamps): premultiplied RGBA,
// blended over the game image with ONE, ONE_MINUS_SRC_ALPHA.
layout(location = 0) in vec2 v_uv;
layout(location = 0) out vec4 o_color;
layout(set = 0, binding = 0) uniform sampler2D u_layer;
void main() { o_color = texture(u_layer, v_uv); }
