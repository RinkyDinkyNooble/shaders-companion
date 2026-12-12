#version 430 core

// The fog's flow around the camera, a cell per block (FogFlow.java; API.md, "Fog"): air as an incompressible fluid that
// the wind drives, walls, glass and closed doors stop and moving entities push, and how much fog it carries. Velocities
// are in blocks a second, each kept on the cell face it crosses (x, y, z: the lower faces), so a closed face is exactly
// closed. One stage per program:
//   STAGE_MASK      which faces are open, from the lattice, and the outside air the near field gives the cell
//   STAGE_MOVE      the air carried along by itself, the wind, what moves through it; the fog carried, spread and renewed
//   STAGE_DIVERGE   what flows out of each cell, and the last step's pressure as a first guess
//   STAGE_PRESSURE  half a sweep of successive over-relaxation (red cells, then black ones)
//   STAGE_PROJECT   the pressure's push, after which as much flows in as out; the texture shader packs read

#ifdef STAGE_PRESSURE
layout(local_size_x = 4, local_size_y = 8, local_size_z = 8) in;
#else
layout(local_size_x = 8, local_size_y = 8, local_size_z = 8) in;
#endif

uniform ivec3 u_Size;            // the window in blocks
uniform ivec3 u_Min;             // its lowest block

// Mask bits: open faces (lower x, y, z, upper x, y, z), air in the cell, under the open sky
const uint FACE_LOW[3] = uint[3](1u, 2u, 4u);
const uint FACE_HIGH[3] = uint[3](8u, 16u, 32u);
const uint AIR = 64u;
const uint SKY = 128u;

bool inside(ivec3 cell) {
    return all(lessThan(uvec3(cell), uvec3(u_Size)));
}

ivec3 along(int axis) {
    return ivec3(axis == 0, axis == 1, axis == 2);
}

#ifdef STAGE_MASK
layout(binding = 0) uniform usampler3D u_Cells;
layout(binding = 1) uniform usampler3D u_Air;
layout(binding = 2) uniform sampler3D u_Near;
layout(rg8ui, binding = 0) writeonly uniform uimage3D u_MaskOut;

uniform ivec3 u_LatticeMin;
uniform ivec3 u_LatticeSize;
uniform int u_Log2Width;
uniform ivec3 u_NearMin;
uniform ivec3 u_NearSize;

const uint STOPS[3] = uint[3](1u, 2u, 4u);
const uint NO_AIR = 8u;
const uint UNDER_SKY = 16u;

// The lattice's air flags of a block; one that isn't loaded counts as open air
uint flagsAt(ivec3 block) {
    if (any(greaterThanEqual(uvec3(block - u_LatticeMin), uvec3(u_LatticeSize)))) {
        return UNDER_SKY;
    }
    ivec3 texel = block & (u_LatticeSize - 1);
    uint cell = texelFetch(u_Cells, texel, 0).r;
    ivec3 tile = ivec3(block.x >> u_Log2Width, block.y >> 7, block.z >> u_Log2Width) & 1;
    uint parity = uint(tile.x | tile.y << 1 | tile.z << 2);
    return (cell >> 31) == 1u && ((cell >> 28) & 7u) == parity ? texelFetch(u_Air, texel, 0).r : UNDER_SKY;
}

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    ivec3 block = u_Min + cell;
    uint flags = flagsAt(block);
    if ((flags & NO_AIR) != 0u) {
        imageStore(u_MaskOut, cell, uvec4(0u));
        return;
    }
    uint mask = AIR | ((flags & UNDER_SKY) != 0u ? SKY : 0u);
    for (int axis = 0; axis < 3; axis++) {
        if ((flags & STOPS[axis]) == 0u) {
            uint blocked = STOPS[axis] | NO_AIR;
            mask |= (flagsAt(block - along(axis)) & blocked) == 0u ? FACE_LOW[axis] : 0u;
            mask |= (flagsAt(block + along(axis)) & blocked) == 0u ? FACE_HIGH[axis] : 0u;
        }
    }
    float air = any(greaterThanEqual(uvec3(block - u_NearMin), uvec3(u_NearSize)))
            ? float((flags & UNDER_SKY) != 0u) : texelFetch(u_Near, block & (u_NearSize - 1), 0).b;
    imageStore(u_MaskOut, cell, uvec4(mask, uint(air * 255.0 + 0.5), 0u, 0u));
}
#endif

#ifdef STAGE_MOVE
layout(binding = 0) uniform usampler3D u_Mask;
layout(binding = 1) uniform sampler3D u_Old;         // the last step's velocity and fog, in the last step's window
layout(rgba16f, binding = 0) writeonly uniform image3D u_NewOut;

uniform ivec3 u_Shift;           // this window's cell 0 in the last one's cells
uniform int u_First;             // 1 when there is no last step
uniform float u_Step;            // seconds
uniform float u_Time;
uniform vec2 u_Wind;             // x and z
uniform int u_Movers;
uniform vec4 u_MoverAt[16];      // centre in this window's cells, how strongly it parts the fog
uniform vec4 u_MoverHalf[16];    // half its box
uniform vec4 u_MoverSpeed[16];   // blocks a second

const float MOST = 8.0;          // no faster than this
const float WIND_PULL = 0.12;    // how fast the wind takes hold of open air, per second
const float STILL = 0.35;        // how fast air indoors comes to rest, per second
const float SPREAD = 0.25;       // fog spreading through still air, square blocks per second
const float RENEW_OPEN = 1.0 / 7.0;
const float RENEW_INDOORS = 1.0 / 14.0;

vec3 windAt(vec3 cell) {
    // Gusts some tens of blocks across, travelling with the wind
    vec3 p = cell + vec3(u_Min & 4095);
    vec2 q = p.xz - u_Wind * u_Time;
    float gust = sin(dot(q, vec2(0.113, 0.067)) + 0.7 * u_Time) + sin(dot(q, vec2(-0.071, 0.149)) - 0.43 * u_Time + p.y * 0.12);
    float lift = sin(dot(q, vec2(0.21, -0.17)) + p.y * 0.2 + 0.9 * u_Time);
    vec2 across = vec2(-u_Wind.y, u_Wind.x);
    float side = sin(dot(q, vec2(0.127, 0.181)) - 0.6 * u_Time);
    vec2 wind = u_Wind * (1.0 + 0.3 * gust) + across * 0.25 * side;
    return vec3(wind.x, 0.12 * length(u_Wind) * lift, wind.y);
}

// The last step's velocity at a point in this window's cells
vec3 velocityAt(vec3 p) {
    vec3 q = p + vec3(u_Shift);
    if (u_First == 1 || any(lessThan(q, vec3(0.5))) || any(greaterThan(q, vec3(u_Size) - 0.5))) {
        return vec3(u_Wind.x, 0.0, u_Wind.y);
    }
    vec3 scale = 1.0 / vec3(u_Size);
    return vec3(textureLod(u_Old, (q + vec3(0.5, 0.0, 0.0)) * scale, 0.0).x,
                textureLod(u_Old, (q + vec3(0.0, 0.5, 0.0)) * scale, 0.0).y,
                textureLod(u_Old, (q + vec3(0.0, 0.0, 0.5)) * scale, 0.0).z);
}

// How much a point is inside a mover, 1 to 0 over the last part of its rim
float within(int i, vec3 p) {
    vec3 d = abs(p - u_MoverAt[i].xyz) / (u_MoverHalf[i].xyz + 0.5);
    return 1.0 - smoothstep(0.6, 1.0, length(d) * 0.75);
}

float fogAt(ivec3 cell, float none) {
    ivec3 old = cell + u_Shift;
    return u_First == 1 || !inside(old) ? none : texelFetch(u_Old, old, 0).w;
}

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    uvec2 here = texelFetch(u_Mask, cell, 0).rg;
    if ((here.r & AIR) == 0u) {
        imageStore(u_NewOut, cell, vec4(0.0));
        return;
    }
    bool open = (here.r & SKY) != 0u;
    float pull = 1.0 - exp(-u_Step * (open ? WIND_PULL : STILL));
    vec3 wind = open ? windAt(vec3(cell) + 0.5) : vec3(0.0);
    vec3 moved = vec3(0.0);
    for (int axis = 0; axis < 3; axis++) {
        if ((here.r & FACE_LOW[axis]) == 0u) {
            continue;
        }
        vec3 face = vec3(cell) + 0.5 - 0.5 * vec3(along(axis));
        float v = velocityAt(face - u_Step * velocityAt(face))[axis];
        v += (wind[axis] - v) * pull;
        for (int i = 0; i < u_Movers; i++) {
            v = mix(v, u_MoverSpeed[i][axis], within(i, face));
        }
        moved[axis] = clamp(v, -MOST, MOST);
    }

    // The fog: carried in through open faces, spread, and back toward what the near field says the place has
    float target = float(here.g) / 255.0;
    float fog = fogAt(cell, target);
    float change = 0.0;
    vec4 low = inside(cell + u_Shift) && u_First == 0 ? texelFetch(u_Old, cell + u_Shift, 0) : vec4(0.0);
    for (int axis = 0; axis < 3; axis++) {
        ivec3 next = along(axis);
        if ((here.r & FACE_LOW[axis]) != 0u) {
            change += (max(low[axis], 0.0) + SPREAD) * (fogAt(cell - next, target) - fog);
        }
        if ((here.r & FACE_HIGH[axis]) != 0u) {
            ivec3 old = cell + next + u_Shift;
            float out_ = u_First == 0 && inside(old) ? texelFetch(u_Old, old, 0)[axis] : 0.0;
            change += (max(-out_, 0.0) + SPREAD) * (fogAt(cell + next, target) - fog);
        }
    }
    fog += u_Step * change;
    fog += (target - fog) * (1.0 - exp(-u_Step * (open ? RENEW_OPEN : RENEW_INDOORS)));
    for (int i = 0; i < u_Movers; i++) {
        fog *= 1.0 - u_MoverAt[i].w * within(i, vec3(cell) + 0.5);
    }
    imageStore(u_NewOut, cell, vec4(moved, clamp(fog, 0.0, 1.0)));
}
#endif

#ifdef STAGE_DIVERGE
layout(binding = 0) uniform usampler3D u_Mask;
layout(binding = 1) uniform sampler3D u_New;
layout(binding = 2) uniform sampler3D u_OldPressure;
layout(r32f, binding = 0) writeonly uniform image3D u_DivergenceOut;
layout(r32f, binding = 1) writeonly uniform image3D u_PressureOut;

uniform ivec3 u_Shift;
uniform int u_First;

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    uint here = texelFetch(u_Mask, cell, 0).r;
    vec3 low = texelFetch(u_New, cell, 0).xyz;
    float divergence = 0.0;
    for (int axis = 0; axis < 3; axis++) {
        if ((here & FACE_HIGH[axis]) != 0u) {
            ivec3 next = cell + along(axis);
            // Past the window's edge the air goes on as it came
            divergence += inside(next) ? texelFetch(u_New, next, 0)[axis] : low[axis];
        }
        divergence -= low[axis];
    }
    ivec3 old = cell + u_Shift;
    bool kept = (here & AIR) != 0u && u_First == 0 && inside(old);
    imageStore(u_DivergenceOut, cell, vec4((here & AIR) != 0u ? divergence : 0.0));
    imageStore(u_PressureOut, cell, vec4(kept ? texelFetch(u_OldPressure, old, 0).r : 0.0));
}
#endif

#ifdef STAGE_PRESSURE
layout(binding = 0) uniform usampler3D u_Mask;
layout(binding = 1) uniform sampler3D u_Divergence;
layout(r32f, binding = 0) uniform image3D u_Pressure;

uniform int u_Colour;

const float OVER = 1.6;

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID) * ivec3(2, 1, 1);
    cell.x += (cell.y + cell.z + u_Colour) & 1;
    uint here = texelFetch(u_Mask, cell, 0).r;
    float faces = float(bitCount(here & 63u));
    if (faces == 0.0) {
        return;
    }
    float sum = 0.0;
    for (int axis = 0; axis < 3; axis++) {
        ivec3 next = along(axis);
        if ((here & FACE_LOW[axis]) != 0u && inside(cell - next)) {
            sum += imageLoad(u_Pressure, cell - next).r;
        }
        if ((here & FACE_HIGH[axis]) != 0u && inside(cell + next)) {
            sum += imageLoad(u_Pressure, cell + next).r;
        }
    }
    float old = imageLoad(u_Pressure, cell).r;
    float solved = (sum - texelFetch(u_Divergence, cell, 0).r) / faces;
    imageStore(u_Pressure, cell, vec4(mix(old, solved, OVER)));
}
#endif

#ifdef STAGE_PROJECT
layout(binding = 0) uniform usampler3D u_Mask;
layout(binding = 1) uniform sampler3D u_New;
layout(binding = 2) uniform sampler3D u_Pressure;
layout(rgba16f, binding = 0) writeonly uniform image3D u_VelocityOut;
layout(rgba16f, binding = 1) writeonly uniform image3D u_FlowOut;

uniform vec2 u_Wind;

float pressureAt(ivec3 cell) {
    return inside(cell) ? texelFetch(u_Pressure, cell, 0).r : 0.0;
}

void main() {
    ivec3 cell = ivec3(gl_GlobalInvocationID);
    uint here = texelFetch(u_Mask, cell, 0).r;
    if ((here & AIR) == 0u) {
        imageStore(u_VelocityOut, cell, vec4(0.0));
        imageStore(u_FlowOut, cell, vec4(0.0));
        return;
    }
    vec4 moved = texelFetch(u_New, cell, 0);
    float pressure = texelFetch(u_Pressure, cell, 0).r;
    vec3 low = vec3(0.0);
    vec3 high = vec3(0.0);
    for (int axis = 0; axis < 3; axis++) {
        ivec3 next = along(axis);
        if ((here & FACE_LOW[axis]) != 0u) {
            low[axis] = moved[axis] - (pressure - pressureAt(cell - next));
        }
        if ((here & FACE_HIGH[axis]) != 0u) {
            high[axis] = (inside(cell + next) ? texelFetch(u_New, cell + next, 0)[axis] : moved[axis]) - (pressureAt(cell + next) - pressure);
        }
    }
    imageStore(u_VelocityOut, cell, vec4(low, moved.w));
    // For the pack: how the air here moves apart from the wind, and its fog
    imageStore(u_FlowOut, cell, vec4((low + high) * 0.5 - vec3(u_Wind.x, 0.0, u_Wind.y), moved.w));
}
#endif
