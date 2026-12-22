// SPDX-License-Identifier: GPL-3.0-or-later
// Bindings shared by all passes of the text fix. Each pass uses some of them.
layout(set = 0, binding = 0) uniform sampler smp; // linear, clamped
layout(set = 0, binding = 1) uniform texture2D texA;
layout(set = 0, binding = 2) uniform texture2D texB;
layout(set = 0, binding = 3) uniform texture2D texC;
layout(set = 0, binding = 5, std430) buffer Bytes { uint words[]; }; // half size, one byte per pixel
layout(set = 0, binding = 6, std430) readonly buffer Tiles {
    uint commands[12]; // for indirect dispatches, see text_fix.cpp
    uint tiles[];      // y << 16 | x of each tile with text in or next to it, 64x64 pixels
};
// stride in words. perTile: work groups along one side of a tile, or 0 to cover the whole image.
layout(push_constant) uniform Push { ivec2 half_; int stride; int perTile; } pc;

ivec2 pixel() {
    if (pc.perTile == 0) return ivec2(gl_GlobalInvocationID.xy);
    int group = int(gl_WorkGroupID.x), inTile = pc.perTile * pc.perTile;
    uint tile = tiles[group / inTile];
    ivec2 first = ivec2(tile & 0xffffu, tile >> 16) * pc.perTile + ivec2(group % pc.perTile, group % inTile / pc.perTile);
    return first * 8 + ivec2(gl_LocalInvocationID.xy);
}

uint maskAt(ivec2 half2) {
    half2 = clamp(half2, ivec2(0), pc.half_ - 1);
    return (words[half2.y * pc.stride + (half2.x >> 2)] >> ((half2.x & 3) * 8)) & 255u;
}
