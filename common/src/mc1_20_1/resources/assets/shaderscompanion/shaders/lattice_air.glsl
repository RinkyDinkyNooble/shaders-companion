// The lattice's air and the near field's passages, for fog_near.csh and fog_flow.csh's STAGE_MASK: put in after their
// #version line (Shaders.source), the uniforms set by FogNear.windows

layout(binding = 0) uniform usampler3D u_Cells;
layout(binding = 1) uniform usampler3D u_Air;

uniform ivec3 u_LatticeMin;      // the lattice window's lowest block
uniform ivec3 u_LatticeSize;     // the lattice window's size in blocks
uniform int u_Log2Width;
uniform ivec3 u_NearMin;         // the near field's lowest block
uniform ivec3 u_NearSize;

// The air flags (Lattice.java)
const uint STOPS[3] = uint[3](1u, 2u, 4u);
const uint NO_AIR = 8u;
const uint UNDER_SKY = 16u;
const uint PARTIAL = 32u;

// A passage texel: how much outside air a way as wide as this one lets in along x, y, z (0 to 31 each), how far the
// lower x, y and z faces are open (0 to 15 each, 0 closed), the near window's tile parity, whether there is air in it
const uint PASSAGE_AIR = 1u << 30;
const uint PASSAGE_KNOWN = 1u << 31;

// A block's cell; 0 where the lattice doesn't know it
uint cellAt(ivec3 block) {
    if (any(greaterThanEqual(uvec3(block - u_LatticeMin), uvec3(u_LatticeSize)))) {
        return 0u;
    }
    uint cell = texelFetch(u_Cells, block & (u_LatticeSize - 1), 0).r;
    ivec3 tile = ivec3(block.x >> u_Log2Width, block.y >> 7, block.z >> u_Log2Width) & 1;
    uint parity = uint(tile.x | tile.y << 1 | tile.z << 2);
    return (cell >> 31) == 1u && ((cell >> 28) & 7u) == parity ? cell : 0u;
}

bool inNear(ivec3 block) {
    return all(lessThan(uvec3(block - u_NearMin), uvec3(u_NearSize)));
}

uint tileOf(ivec3 block) {
    ivec3 tile = block >> findMSB(u_NearSize) & 1;
    return uint(tile.x | tile.y << 1 | tile.z << 2) << 27;
}

// A block's passage; 0 where it isn't worked out
uint passageAt(usampler3D passages, ivec3 block) {
    uint passage = inNear(block) ? texelFetch(passages, block & (u_NearSize - 1), 0).r : 0u;
    return (passage & (PASSAGE_KNOWN | 7u << 27)) == (PASSAGE_KNOWN | tileOf(block)) ? passage : 0u;
}

uint faceOf(uint passage, int axis) {
    return passage >> (15 + 4 * axis) & 15u;
}

