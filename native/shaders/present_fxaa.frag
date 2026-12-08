#version 450
// FXAA (luma edge search, after Timothy Lottes' FXAA 3.11 "console" variant, rewritten).
// Applied to the final 1280x720 frame on its way to the screen.
layout(location = 0) in vec2 v_uv;
layout(location = 0) out vec4 o_color;
layout(set = 0, binding = 0) uniform sampler2D u_frame;
layout(push_constant) uniform PC { vec4 rcp_frame; } pc;   // xy = 1/size, z = enable

float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }

void main() {
    vec2 uv = v_uv;
    vec2 px = pc.rcp_frame.xy;
    vec3 rgbM = texture(u_frame, uv).rgb;
    if (pc.rcp_frame.z < 0.5) { o_color = vec4(rgbM, 1.0); return; }
    vec3 rgbNW = texture(u_frame, uv + vec2(-1.0, -1.0) * px).rgb;
    vec3 rgbNE = texture(u_frame, uv + vec2( 1.0, -1.0) * px).rgb;
    vec3 rgbSW = texture(u_frame, uv + vec2(-1.0,  1.0) * px).rgb;
    vec3 rgbSE = texture(u_frame, uv + vec2( 1.0,  1.0) * px).rgb;
    float lNW = luma(rgbNW), lNE = luma(rgbNE), lSW = luma(rgbSW), lSE = luma(rgbSE), lM = luma(rgbM);
    float lMin = min(lM, min(min(lNW, lNE), min(lSW, lSE)));
    float lMax = max(lM, max(max(lNW, lNE), max(lSW, lSE)));
    if (lMax - lMin < max(0.0312, lMax * 0.125)) { o_color = vec4(rgbM, 1.0); return; }
    vec2 dir = vec2(-((lNW + lNE) - (lSW + lSE)), ((lNW + lSW) - (lNE + lSE)));
    float dirReduce = max((lNW + lNE + lSW + lSE) * (0.25 * 0.125), 1.0 / 128.0);
    float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);
    dir = clamp(dir * rcpDirMin, vec2(-8.0), vec2(8.0)) * px;
    vec3 rgbA = 0.5 * (texture(u_frame, uv + dir * (1.0 / 3.0 - 0.5)).rgb +
                       texture(u_frame, uv + dir * (2.0 / 3.0 - 0.5)).rgb);
    vec3 rgbB = rgbA * 0.5 + 0.25 * (texture(u_frame, uv + dir * -0.5).rgb +
                                     texture(u_frame, uv + dir *  0.5).rgb);
    float lB = luma(rgbB);
    o_color = vec4((lB < lMin || lB > lMax) ? rgbA : rgbB, 1.0);
}
