// SPDX-License-Identifier: GPL-3.0-or-later
// Bindings shared by all passes of the text fix. Each pass uses some of them.
layout(set = 0, binding = 0) uniform sampler smp; // linear, clamped
layout(set = 0, binding = 1) uniform texture2D texA;
layout(set = 0, binding = 2) uniform texture2D texB;
layout(set = 0, binding = 3) uniform texture2D texC;
layout(set = 0, binding = 5, std430) buffer Bytes { uint words[]; }; // half size, one byte per pixel
layout(push_constant) uniform Push { ivec2 half_; int stride; } pc;   // stride in words

uint maskAt(ivec2 half2) {
    half2 = clamp(half2, ivec2(0), pc.half_ - 1);
    return (words[half2.y * pc.stride + (half2.x >> 2)] >> ((half2.x & 3) * 8)) & 255u;
}
