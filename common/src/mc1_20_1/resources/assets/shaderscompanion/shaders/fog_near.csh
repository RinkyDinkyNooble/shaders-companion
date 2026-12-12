#version 430 core

// The fog's near field for one 16-block section, a texel per block (FogNear.java; API.md, "Fog"): the sky light and the
// lamp light the light engine gives the block, and how much outside air reaches it. Outside air is 1 under the open sky
// and drops by 1/16 a block along the shortest way through open blocks, which walls, glass and closed doors stop. One
// pass moves it by a block; the passes after a change settle it (the only state that doesn't change is the right one).

layout(local_size_x = 8, local_size_y = 8, local_size_z = 8) in;

layout(binding = 0) uniform usampler3D u_Cells;
layout(binding = 1) uniform usampler3D u_Air;
layout(rgba8, binding = 0) uniform image3D u_Near;

uniform ivec3 u_SectionMin;      // the section's lowest block
uniform ivec3 u_LatticeMin;      // the lattice window's lowest block
uniform ivec3 u_LatticeSize;     // the lattice window's size in blocks
uniform int u_Log2Width;
uniform ivec3 u_NearMin;         // the near field's lowest block
uniform ivec3 u_NearSize;
uniform int u_First;             // 1 for a section's first pass: its texels still hold another place's

const uint STOPS[3] = uint[3](1u, 2u, 4u);
const uint NO_AIR = 8u;
const uint UNDER_SKY = 16u;
const float STEP = 1.0 / 16.0;

uint cellAt(ivec3 block) {
    if (any(greaterThanEqual(uvec3(block - u_LatticeMin), uvec3(u_LatticeSize)))) {
        return 0u;
    }
    uint cell = texelFetch(u_Cells, block & (u_LatticeSize - 1), 0).r;
    ivec3 tile = ivec3(block.x >> u_Log2Width, block.y >> 7, block.z >> u_Log2Width) & 1;
    uint parity = uint(tile.x | tile.y << 1 | tile.z << 2);
    return (cell >> 31) == 1u && ((cell >> 28) & 7u) == parity ? cell : 0u;
}

void main() {
    ivec3 block = u_SectionMin + ivec3(gl_GlobalInvocationID);
    ivec3 texel = block & (u_NearSize - 1);
    uint cell = cellAt(block);
    if (cell == 0u) {
        // Not loaded: counts as outside
        imageStore(u_Near, texel, vec4(1.0, 0.0, 1.0, 1.0));
        return;
    }
    uint flags = texelFetch(u_Air, block & (u_LatticeSize - 1), 0).r;
    if ((flags & NO_AIR) != 0u) {
        imageStore(u_Near, texel, vec4(0.0));
        return;
    }
    float sky = float((cell >> 4) & 15u) / 15.0;
    float lamp = float(cell & 15u) / 15.0;
    float air = 0.0;
    if ((flags & UNDER_SKY) != 0u) {
        air = 1.0;
    } else if (u_First == 1) {
        // The sky light as a first guess: right but for glass and doors
        air = sky;
    } else {
        for (int i = 0; i < 6; i++) {
            int axis = i >> 1;
            if ((flags & STOPS[axis]) != 0u) {
                continue;
            }
            ivec3 next = block;
            next[axis] += (i & 1) * 2 - 1;
            uint nextCell = cellAt(next);
            if (nextCell == 0u) {
                continue;
            }
            uint nextFlags = texelFetch(u_Air, next & (u_LatticeSize - 1), 0).r;
            if ((nextFlags & (STOPS[axis] | NO_AIR)) != 0u) {
                continue;
            }
            // Past the near field's edge its texels are another place's: the sky light there instead
            float nextAir = any(greaterThanEqual(uvec3(next - u_NearMin), uvec3(u_NearSize)))
                    ? float((nextCell >> 4) & 15u) / 15.0 : imageLoad(u_Near, next & (u_NearSize - 1)).b;
            air = max(air, nextAir - STEP);
        }
    }
    imageStore(u_Near, texel, vec4(sky, lamp, air, 1.0));
}
