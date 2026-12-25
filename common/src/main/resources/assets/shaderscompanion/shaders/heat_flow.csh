#version 430 core

// A step of the hot air around the camera, a cell per block (HeatField.java; API.md, "Heat"). A cell takes heat from the
// hot blocks in and beside it, is fed from below by the air that rises, mixes with its open sides and cools. Walls, glass
// and closed doors stop it, so hot air gathers under a ceiling and leaves by the openings; under the open sky the wind
// carries it sideways and rain cools it. Heat runs from 0 to 1 (air right over lava).

layout(local_size_x = 8, local_size_y = 8, local_size_z = 8) in;

layout(binding = 0) uniform usampler3D u_Air;     // the lattice's air flags (r) and the blocks' heat (g)
layout(binding = 1) uniform sampler3D u_Heat;     // the last step's
layout(r16f, binding = 0) writeonly uniform image3D u_HeatOut;

uniform ivec3 u_LatticeSize;     // the lattice window's size in blocks
uniform ivec3 u_FieldSize;       // this field's
uniform ivec3 u_BoxMin;          // the lowest block of the box worked out now
uniform ivec3 u_HeldMin;         // the box the last step left; what lies outside it is another place's, or old
uniform ivec3 u_HeldMax;
uniform vec2 u_Wind;             // blocks a second along x and z, under the open sky
uniform float u_Rain;            // 0 to 1
uniform float u_Step;            // seconds
// Hot structures of other mods (a running reactor): their lowest and highest blocks, and how much their outside heats the air
const int MOST = 16;
uniform int u_Structures;
uniform ivec3 u_StructureMin[MOST];
uniform ivec3 u_StructureMax[MOST];
uniform float u_StructureHeat[MOST];

// The air flags (BlockLooks.java)
const uint STOPS_X = 1u;
const uint STOPS_Y = 2u;
const uint STOPS_Z = 4u;
const uint NO_AIR = 8u;
const uint UNDER_SKY = 16u;

// What a cell gives on in a second: upward, to its sides, to the cell over or under it by mixing, and away
const float RISE = 2.4;
const float SIDES = 1.5;
const float MIX_UP = 0.25;
const float COOL = 0.45;
const float COOL_IN_RAIN = 1.0;
// Under a ceiling it turns to the sides, and keeps its heat longer
const float SIDES_UNDER = 4.0;
// Air rises freely where it is this much hotter than the air over it, as a share of its heat
const float LIFTS = 0.12;
const float COOL_UNDER = 0.12;
// How fast air beside a hot block takes its heat
const float WARM = 5.0;
// What the air takes of the heat of a block beside it, and of one over it
const float FROM_SIDE = 0.55;
const float FROM_ABOVE = 0.2;
// Near the ground the wind is weaker than the one the clouds and the fog go by
const float WIND = 0.5;

// A block's air flags, and how much it heats the air (0 to 1)
struct Block {
    uint flags;
    float heat;
};

Block blockAt(ivec3 block) {
    uvec2 texel = texelFetch(u_Air, block & (u_LatticeSize - 1), 0).rg;
    Block found = Block(texel.r, float(texel.g) / 255.0);
    for (int i = 0; i < u_Structures; i++) {
        if (all(greaterThanEqual(block, u_StructureMin[i])) && all(lessThanEqual(block, u_StructureMax[i]))) {
            found.heat = max(found.heat, u_StructureHeat[i]);
        }
    }
    return found;
}

float heatAt(ivec3 block) {
    bool held = all(greaterThanEqual(block, u_HeldMin)) && all(lessThan(block, u_HeldMax));
    return held ? texelFetch(u_Heat, block & (u_FieldSize - 1), 0).r : 0.0;
}

void main() {
    ivec3 block = u_BoxMin + ivec3(gl_GlobalInvocationID);
    ivec3 texel = block & (u_FieldSize - 1);
    Block here = blockAt(block);
    if ((here.flags & NO_AIR) != 0u) {
        // A hot block holds its heat, or the air at its face would read half of it
        imageStore(u_HeatOut, texel, vec4(here.heat));
        return;
    }
    const ivec3 SIDE[4] = ivec3[4](ivec3(-1, 0, 0), ivec3(1, 0, 0), ivec3(0, 0, -1), ivec3(0, 0, 1));
    float heat = heatAt(block);
    float source = here.heat;

    // The sides: a closed one gives and takes nothing
    float beside[4];
    float sides = 0.0;
    for (int i = 0; i < 4; i++) {
        uint stops = NO_AIR | (i < 2 ? STOPS_X : STOPS_Z);
        Block other = blockAt(block + SIDE[i]);
        beside[i] = ((other.flags | here.flags) & stops) == 0u ? heatAt(block + SIDE[i]) : heat;
        sides += beside[i] * 0.25;
        source = max(source, other.heat * FROM_SIDE);
    }

    Block below = blockAt(block - ivec3(0, 1, 0));
    Block above = blockAt(block + ivec3(0, 1, 0));
    source = max(source, max(below.heat, above.heat * FROM_ABOVE));
    // Over a floor the air that rises comes in from the sides
    float fed = ((below.flags | here.flags) & (NO_AIR | STOPS_Y)) == 0u ? heatAt(block - ivec3(0, 1, 0)) : sides;
    bool ceiling = ((above.flags | here.flags) & (NO_AIR | STOPS_Y)) != 0u;
    float over = ceiling ? heat : heatAt(block + ivec3(0, 1, 0));

    // Cooler air follows from below only as far as this air rises: a hot layer under a ceiling, or under hotter air, stays
    float follows = fed > heat ? 1.0 : clamp((heat - over) / max(LIFTS * heat, 1e-4), 0.0, 1.0);
    float change = RISE * follows * (fed - heat) + (ceiling ? SIDES_UNDER : SIDES) * (sides - heat) + MIX_UP * (over - heat);
    float cool = ceiling ? COOL_UNDER : COOL;
    if ((here.flags & UNDER_SKY) != 0u) {
        cool += COOL_IN_RAIN * u_Rain;
        vec2 wind = clamp(u_Wind * WIND, vec2(-4.0), vec2(4.0));
        change += abs(wind.x) * (beside[wind.x > 0.0 ? 0 : 1] - heat) + abs(wind.y) * (beside[wind.y > 0.0 ? 2 : 3] - heat);
    }
    heat += u_Step * (change - cool * heat);
    heat += max(source - heat, 0.0) * min(WARM * u_Step, 1.0);
    // (Down to nothing in the end, rather than ever less)
    imageStore(u_HeatOut, texel, vec4(clamp(heat - 1.0e-5, 0.0, 1.0)));
}
