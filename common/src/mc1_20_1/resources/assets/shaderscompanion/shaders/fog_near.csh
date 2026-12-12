#version 430 core

// The fog's near field for one 16-block section, a texel per block (FogNear.java; API.md, "Fog"). One stage per program:
//   STAGE_PASSAGE   how wide the way through each block is along each axis, and how far the faces between blocks are
//                   open, from the lattice's air flags and quarter-block shapes; once after a change
//   STAGE_SPREAD    the sky light and the lamp light the light engine gives the block, and how much outside air reaches
//                   it: 1 under the open sky, less by 1/16 a block along the best open way in, and cut where that way
//                   narrows: a cave's mouth passes all of it, a door about half, a hole of one block a third. Walls,
//                   glass and closed doors stop it. One pass moves it by a block; the passes after a change settle it
//                   (the only state that doesn't change is the right one)

layout(local_size_x = 8, local_size_y = 8, local_size_z = 8) in;

layout(binding = 0) uniform usampler3D u_Cells;
layout(binding = 1) uniform usampler3D u_Air;

uniform ivec3 u_SectionMin;      // the section's lowest block
uniform ivec3 u_LatticeMin;      // the lattice window's lowest block
uniform ivec3 u_LatticeSize;     // the lattice window's size in blocks
uniform int u_Log2Width;
uniform ivec3 u_NearMin;         // the near field's lowest block
uniform ivec3 u_NearSize;

const uint STOPS[3] = uint[3](1u, 2u, 4u);
const uint NO_AIR = 8u;
const uint UNDER_SKY = 16u;
const uint PARTIAL = 32u;

// A passage texel: how much outside air a way as wide as this one lets in along x, y, z (0 to 31 each), how far the
// lower x, y and z faces are open (0 to 15 each, 0 closed), the near window's tile parity, whether there is air in it
const uint PASSAGE_AIR = 1u << 30;
const uint PASSAGE_KNOWN = 1u << 31;

uint cellAt(ivec3 block) {
    if (any(greaterThanEqual(uvec3(block - u_LatticeMin), uvec3(u_LatticeSize)))) {
        return 0u;
    }
    uint cell = texelFetch(u_Cells, block & (u_LatticeSize - 1), 0).r;
    ivec3 tile = ivec3(block.x >> u_Log2Width, block.y >> 7, block.z >> u_Log2Width) & 1;
    uint parity = uint(tile.x | tile.y << 1 | tile.z << 2);
    return (cell >> 31) == 1u && ((cell >> 28) & 7u) == parity ? cell : 0u;
}

uint tileOf(ivec3 block) {
    ivec3 tile = (block / u_NearSize - ivec3(lessThan(block % u_NearSize, ivec3(0)))) & 1;
    return uint(tile.x | tile.y << 1 | tile.z << 2) << 27;
}

ivec3 along(int axis) {
    return ivec3(axis == 0, axis == 1, axis == 2);
}

#ifdef STAGE_PASSAGE
layout(binding = 2) uniform usampler3D u_Shape;
layout(r32ui, binding = 0) writeonly uniform uimage3D u_PassageOut;

// A block's 4 x 4 x 4 quarter cells seen along an axis: 16 places of two words' bits
const uvec2 ALL[3] = uvec2[3](uvec2(0x11111111u), uvec2(0xFFFFu, 0u), uvec2(0x000F000Fu));
// A way this many blocks in area lets all the air in, and how fast a smaller one lets in less
const float WIDE = 7.0;
const float NARROWS = 0.6;

// The centre, then along each axis the blocks 1 and 2 below it and 1 and 2 above it
struct Block {
    bool known;
    uint flags;
    uvec2 shape;
};
Block blocks[13];

int slotOf(int axis, int offset) {
    return offset == 0 ? 0 : 1 + axis * 4 + (offset < 0 ? -offset - 1 : offset + 1);
}

void load(int slot, ivec3 block) {
    Block b = Block(cellAt(block) != 0u, 0u, uvec2(0u));
    if (b.known) {
        ivec3 texel = block & (u_LatticeSize - 1);
        b.flags = texelFetch(u_Air, texel, 0).r;
        b.shape = (b.flags & NO_AIR) != 0u ? uvec2(0xFFFFFFFFu) : (b.flags & PARTIAL) != 0u ? texelFetch(u_Shape, texel, 0).rg : uvec2(0u);
    }
    blocks[slot] = b;
}

// What the block covers seen along the axis
uvec2 covered(int slot, int axis) {
    uvec2 s = blocks[slot].shape;
    if ((blocks[slot].flags & STOPS[axis]) != 0u) {
        return ALL[axis];
    }
    if (axis == 1) {
        s.x |= s.y;
        return uvec2((s.x | s.x >> 16) & 0xFFFFu, 0u);
    }
    int step_ = axis == 0 ? 1 : 4;
    return (s | s >> step_ | s >> 2 * step_ | s >> 3 * step_) & ALL[axis];
}

// What its lowest or highest layer of quarter cells along the axis covers: its side of the face to the next block
uvec2 layer(int slot, int axis, bool high) {
    uvec2 s = blocks[slot].shape;
    if (axis == 1) {
        return uvec2(high ? s.y >> 16 : s.x & 0xFFFFu, 0u);
    }
    return (high ? s >> (axis == 0 ? 3 : 12) : s) & ALL[axis];
}

int holes(uvec2 cover, int axis) {
    uvec2 open = ALL[axis] & ~cover;
    return bitCount(open.x) + bitCount(open.y);
}

// How open 16 places are: three quarters count as all
float share(int open) {
    return min(float(open) / 12.0, 1.0);
}

// How open a block is along the axis the air moves, 0 to 1
float opening(int slot, int axis) {
    return share(holes(covered(slot, axis), axis));
}

// How far the way along the axis reaches to the sides on another one, in blocks, the centre included and 3 at most:
// blocks beside it that are open along the axis too, as long as no wall lies between
float across(int axis, int side, float own) {
    float sum = own;
    for (int way = -1; way <= 1; way += 2) {
        for (int i = 1; i <= 2; i++) {
            int from = slotOf(side, (i - 1) * way);
            int to = slotOf(side, i * way);
            float next = opening(to, axis);
            if (next <= 0.0 || holes(layer(from, side, way > 0) | layer(to, side, way < 0), side) < 4) {
                break;
            }
            sum += next;
        }
    }
    return min(sum, 3.0);
}

void main() {
    ivec3 block = u_SectionMin + ivec3(gl_GlobalInvocationID);
    ivec3 texel = block & (u_NearSize - 1);
    load(0, block);
    uint passage = PASSAGE_KNOWN | tileOf(block);
    if (!blocks[0].known || (blocks[0].flags & NO_AIR) != 0u) {
        imageStore(u_PassageOut, texel, uvec4(passage));
        return;
    }
    passage |= PASSAGE_AIR;
    for (int axis = 0; axis < 3; axis++) {
        for (int i = 1; i <= 2; i++) {
            load(slotOf(axis, -i), block - i * along(axis));
            load(slotOf(axis, i), block + i * along(axis));
        }
    }
    for (int axis = 0; axis < 3; axis++) {
        float own = opening(0, axis);
        float lets = 1.0;
        if (own > 0.0) {
            float area = across(axis, (axis + 1) % 3, own) * across(axis, (axis + 2) % 3, own) / own;
            lets = min(pow(area / WIDE, NARROWS), 1.0);
        }
        passage |= uint(lets * 31.0 + 0.5) << (5 * axis);

        // The lower face. A block that stops air along the axis still opens to the side its wall doesn't lie on
        int below = slotOf(axis, -1);
        if (!blocks[below].known) {
            continue;
        }
        uvec2 low = layer(0, axis, false);
        uvec2 high = layer(below, axis, true);
        bool wallHere = own <= 0.0;
        bool wallBelow = opening(below, axis) <= 0.0;
        if (wallHere && !(holes(layer(0, axis, true), axis) == 0 && holes(low, axis) > 0)
                || wallBelow && !(holes(layer(below, axis, false), axis) == 0 && holes(high, axis) > 0)) {
            continue;
        }
        bool walls = wallHere || wallBelow;
        int open = holes(walls ? low | high : covered(0, axis) | covered(below, axis), axis);
        float most = walls ? 1.0 : min(own, opening(below, axis));
        if (open > 0) {
            // As open as the narrower of the two, unless they cover different parts of it
            float face = pow(min(share(open) / most, 1.0), NARROWS);
            passage |= uint(max(face * 15.0 + 0.5, 1.0)) << (15 + 4 * axis);
        }
    }
    imageStore(u_PassageOut, texel, uvec4(passage));
}
#endif

#ifdef STAGE_SPREAD
layout(binding = 2) uniform usampler3D u_Passage;
layout(rgba8, binding = 0) uniform image3D u_Near;

uniform int u_First;             // 1 for a section's first pass: its texels still hold another place's

const float STEP = 1.0 / 16.0;
// Blocks of sky above a block looked at in a pass
const int SKY_STEPS = 8;

bool inWindow(ivec3 block) {
    return all(lessThan(uvec3(block - u_NearMin), uvec3(u_NearSize)));
}

// 0 for a block whose passage isn't worked out
uint passageAt(ivec3 block) {
    uint passage = texelFetch(u_Passage, block & (u_NearSize - 1), 0).r;
    return (passage & (PASSAGE_KNOWN | 7u << 27)) == (PASSAGE_KNOWN | tileOf(block)) ? passage : 0u;
}

float lets(uint passage, int axis) {
    return float(passage >> (5 * axis) & 31u) / 31.0;
}

// What comes down from the open sky over the block: all of it, less below a hole in a roof
float fromSky(ivec3 block, uint passage) {
    float narrowest = lets(passage, 1);
    for (int i = 1; i < SKY_STEPS; i++) {
        uint above = inWindow(block + ivec3(0, i, 0)) ? passageAt(block + ivec3(0, i, 0)) : 0u;
        if (above == 0u) {
            return narrowest;
        }
        narrowest = min(narrowest, lets(above, 1));
    }
    ivec3 up = block + ivec3(0, SKY_STEPS, 0);
    return inWindow(up) && passageAt(up) != 0u ? min(narrowest, imageLoad(u_Near, up & (u_NearSize - 1)).b) : narrowest;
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
    uint passage = passageAt(block);
    if ((passage & PASSAGE_AIR) == 0u) {
        imageStore(u_Near, texel, vec4(0.0));
        return;
    }
    uint flags = texelFetch(u_Air, block & (u_LatticeSize - 1), 0).r;
    float sky = float((cell >> 4) & 15u) / 15.0;
    float lamp = float(cell & 15u) / 15.0;
    bool under = (flags & UNDER_SKY) != 0u;
    float air = 0.0;
    if (u_First == 1) {
        // The sky light as a first guess: right but for glass, doors and holes
        air = under ? 1.0 : sky;
    } else {
        air = under ? fromSky(block, passage) : 0.0;
        for (int i = 0; i < 6 && air < 1.0; i++) {
            int axis = i >> 1;
            bool up = (i & 1) == 1;
            ivec3 next = block + (up ? 1 : -1) * along(axis);
            if (!inWindow(next)) {
                // Past the near field's edge its texels are another place's: the sky light there instead
                uint nextCell = cellAt(next);
                if (nextCell != 0u && ((flags | texelFetch(u_Air, next & (u_LatticeSize - 1), 0).r) & STOPS[axis]) == 0u) {
                    air = max(air, float((nextCell >> 4) & 15u) / 15.0 - STEP);
                }
                continue;
            }
            uint other = passageAt(next);
            uint face = (up ? other : passage) >> (15 + 4 * axis) & 15u;
            if (face == 0u || (other & PASSAGE_AIR) == 0u) {
                continue;
            }
            float cut = float(face) / 15.0 * min(lets(passage, axis) / max(lets(other, axis), 1.0 / 31.0), 1.0);
            air = max(air, imageLoad(u_Near, next & (u_NearSize - 1)).b * cut - STEP);
        }
    }
    imageStore(u_Near, texel, vec4(sky, lamp, air, 1.0));
}
#endif
