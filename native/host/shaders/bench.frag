#version 450
// Driver benchmark load: an integer hash per pixel, iterated. Integer math is exact on every conforming driver, so the
// CPU computes the same values and the launcher checks the rendered image bit for bit (jsx_vkprobe.c bench_ref).
layout(push_constant) uniform P { uint frame; uint iters; } pc;
layout(location = 0) out vec4 o;
uint hash(uint x)
{
    x ^= x >> 16; x *= 0x7feb352du;
    x ^= x >> 15; x *= 0x846ca68bu;
    x ^= x >> 16;
    return x;
}
void main()
{
    uvec2 q = uvec2(gl_FragCoord.xy);
    uint h = q.x * 73856093u ^ q.y * 19349663u ^ pc.frame * 83492791u;
    for (uint i = 0u; i < pc.iters; i++) h = hash(h + i);
    o = vec4(float(h & 255u), float((h >> 8) & 255u), float((h >> 16) & 255u), 255.0) / 255.0;
}
