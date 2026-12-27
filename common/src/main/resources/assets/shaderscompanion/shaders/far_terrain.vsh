#version 430 core

// Far terrain quads by vertex pulling: no vertex attributes but the record, from
// the draw's base instance through a per-instance attribute. Drawn through a shared index pattern (4 vertices a quad,
// the command's base vertex its range's first quad times 4), so gl_VertexID / 4 is the quad in the geometry buffer and
// gl_VertexID % 4 its corner, and the vertex cache runs this once per corner. Quad layout: NodeMesh. Writes the far
// data as API.md's "Far terrain" defines it (normal, light, the block.properties id, the light emission) and the
// view-space z for the protocol's depth; jittered for the shader pack's TAA as its gbuffers are. Compiled with VIEW for
// the mod's own views (FarViews, far_view.fsh): no jitter, and a mirror view's cut plane as a clip distance.

layout(std430, binding = 0) readonly buffer Geometry { uint geometry[]; };
layout(std430, binding = 1) readonly buffer Records { int records[]; };
layout(std430, binding = 4) readonly buffer Colours { uint colours[]; };
layout(std430, binding = 5) readonly buffer Info { uint info[]; };
layout(std430, binding = 6) readonly buffer Biomes { uint biomeColours[]; };

layout(location = 0) in int a_Record;

uniform mat4 u_ViewProjection; // camera-relative positions to clip space
uniform ivec3 u_CameraBlock;
uniform vec3 u_CameraFrac;
uniform int u_StateCount;      // states with colours (others draw grey)
uniform int u_BiomeCount;      // biomes with colours
uniform int u_Translucent;     // 1 in the water and glass pass
uniform vec2 u_Jitter;         // added to clip-space x and y (times w): the pack's TAA offset, 0 without
uniform vec4 u_ViewZ;          // the view matrix's z row (gbufferModelView's): view-space z of a camera-relative position
uniform vec2 u_PlantFade;      // PLANT_SHADE fades out from x to y blocks, before level 0 ends (coarser levels know no plants)
uniform int u_WaterState;      // the far water's state id (-1 while unknown)
uniform int u_SeaLevel;        // the level's sea level: the sea's top block is the one below it
#ifdef VIEW
uniform vec4 u_ClipPlane;      // a mirror view's cut plane for camera-relative positions, drawn where it is 0 or more; (0, 0, 0, 1) for none
uniform float u_WaterCut;      // 1 for a level mirror plane: far water less than a voxel above it is the mirror's own water
#endif

out vec3 v_Position;
out float v_ViewZ;
flat out vec4 v_Albedo;
flat out vec4 v_Data;

// RECORD_INTS (FarGpuBuffers: the ints of a node's record) is defined by the mod as it compiles this (FarGl)

// A planted face's colour factor (word 1's top bit: a level-0 up face with a plant on it, which the far terrain leaves
// out), on its encoded colour. Measured at the seam: the chunk terrain shows a block with a plant on it at 0.58 of a bare
// grass top's luminance (linear), 0.594 against the far terrain's 0.98, and 0.594 ^ (1 / 2.2) = 0.79
const float PLANT_SHADE = 0.79;
// Per direction (Minecraft's Direction order: down, up, north, south, west, east): the normal's axis and the in-plane
// axes u and v (NodeMesh)
const int NORMAL_AXIS[6] = int[6](1, 1, 2, 2, 0, 0);
const int U_AXIS[6] = int[6](0, 0, 0, 0, 2, 2);
const int V_AXIS[6] = int[6](2, 2, 1, 1, 1, 1);
const vec3 NORMAL[6] = vec3[6](vec3(0, -1, 0), vec3(0, 1, 0), vec3(0, 0, -1), vec3(0, 0, 1), vec3(-1, 0, 0), vec3(1, 0, 0));
// Corners u0 v0, u1 v0, u1 v1, u0 v1 (the index pattern's triangles 0 1 2 and 0 2 3), counter-clockwise seen from the
// face's side when u x v points along the normal; up, north and east faces swap corners 1 and 3

vec3 unpackColour(uint c) {
    return vec3(c & 255u, (c >> 8) & 255u, (c >> 16) & 255u) / 255.0;
}

vec2 octEncode(vec3 n) {
    n /= abs(n.x) + abs(n.y) + abs(n.z);
    vec2 e = n.z >= 0.0 ? n.xy : (1.0 - abs(n.yx)) * vec2(n.x >= 0.0 ? 1.0 : -1.0, n.y >= 0.0 ? 1.0 : -1.0);
    return e * 0.5 + 0.5;
}

float pack88(float hi, float lo) {
    return (round(clamp(hi, 0.0, 1.0) * 255.0) * 256.0 + round(clamp(lo, 0.0, 1.0) * 255.0)) / 65535.0;
}

// The height of a water surface whose voxel's top is at top (blocks), as the chunk terrain draws still water: 1/9 below
// the top of its block. A coarser voxel rounds the water up to its top; one that holds the sea's top block puts its
// surface at the sea's, so every level's sea lies where the chunk terrain's does (other water keeps its voxel's top)
float waterSurface(int top, int level) {
    int size = 1 << level;
    if (level > 0 && u_SeaLevel - 1 >= top - size && u_SeaLevel - 1 < top) {
        return float(u_SeaLevel) - 1.0 / 9.0;
    }
    return float(top) - 1.0 / 9.0;
}

void main() {
    int quad = gl_VertexID >> 2;
    int corner = gl_VertexID & 3;
    uint w0 = geometry[quad * 2];
    uint w1 = geometry[quad * 2 + 1];
    int base = a_Record * RECORD_INTS;
    ivec3 origin = ivec3(records[base], records[base + 1], records[base + 2]);
    int level = records[base + 3];
    int paletteBase = records[base + 5];

    int dir = int((w0 >> 25) & 7u);
    if (dir == 1 || dir == 2 || dir == 5) {
        corner = (corner == 1 || corner == 3) ? 4 - corner : corner;
    }
    ivec3 p = ivec3(w0 & 31u, (w0 >> 5) & 31u, (w0 >> 10) & 31u);
    // An inside face (word 0's bit 28) lies on the voxel's other side and looks into the voxel
    p[NORMAL_AXIS[dir]] += (dir & 1) ^ int((w0 >> 28) & 1u);
    p[U_AXIS[dir]] += corner == 1 || corner == 2 ? int((w0 >> 15) & 31u) + 1 : 0;
    p[V_AXIS[dir]] += corner >= 2 ? int((w0 >> 20) & 31u) + 1 : 0;
    vec3 position = vec3(origin - u_CameraBlock + p * (1 << level)) - u_CameraFrac;

    uint entry = geometry[paletteBase + int(w1 & 0x3FFFu)];
    uint state = entry & 0xFFFFFu;
    // Water's up faces, and the top edge of its side faces (the steps between levels), at the water's surface
    if (int(state) == u_WaterState && (dir == 1 || (dir >= 2 && corner >= 2))) {
        int top = origin.y + p.y * (1 << level);
        position.y += waterSurface(top, level) - float(top);
    }
    v_Position = position;
    v_ViewZ = dot(u_ViewZ, vec4(position, 1.0));
    gl_Position = u_ViewProjection * vec4(position, 1.0);
#ifndef VIEW
    gl_Position.xy += u_Jitter * gl_Position.w;
#endif

    uint biome = entry >> 20;
    vec4 albedo = vec4(0.5, 0.5, 0.5, 1.0);
    uint stateInfo = 0u;
    // The light in front of the face, or the light its model is drawn with where that is more, as in the chunk terrain
    uint light = (w1 >> 14) & 255u;
    uint blockLight = light & 15u;
    uint skyLight = light >> 4;
    if (int(state) < u_StateCount) {
        uint c = colours[state * 8u + uint(dir)];
        blockLight = max(blockLight, (colours[state * 8u + 6u] >> uint(4 * dir)) & 15u);
        skyLight = max(skyLight, (colours[state * 8u + 7u] >> uint(4 * dir)) & 15u);
        stateInfo = info[state];
        if (c != 0u) {
            albedo = vec4(unpackColour(c), float(c >> 24) / 255.0);
            uint kind = (stateInfo >> uint(2 * dir)) & 3u;
            if (kind != 0u && int(biome) < u_BiomeCount) {
                albedo.rgb *= unpackColour(biomeColours[biome * 4u + kind - 1u]);
            }
        }
    }
    if ((w1 >> 31) != 0u) {
        // The plants the far terrain leaves out darken the ground they stand on (their colour, shadows and occlusion)
        albedo.rgb *= mix(PLANT_SHADE, 1.0, smoothstep(u_PlantFade.x, u_PlantFade.y, length(position)));
    }
    albedo.a = u_Translucent != 0 ? max(albedo.a, 1.0 / 255.0) : 1.0;
    v_Albedo = albedo;
    vec2 oct = octEncode(NORMAL[dir]);
    // As the views' data texture (API.md): normal, light (block high, sky low), block.properties id + 1, the block's own
    // light emission / 15
    v_Data = vec4(pack88(oct.x, oct.y), pack88(float(blockLight) / 15.0, float(skyLight) / 15.0), float(stateInfo >> 16) / 65535.0,
            float((stateInfo >> 12) & 15u) / 15.0);
#ifdef VIEW
    // Far water other than the sea can stand up to a voxel above its surface (a coarser level rounds it up to its voxel's
    // top): within a voxel above a level mirror plane it is the mirror's own water, cut with what lies behind
    float lift = int(state) == u_WaterState ? u_WaterCut * float(1 << level) : 0.0;
    gl_ClipDistance[0] = dot(u_ClipPlane.xyz, position) + u_ClipPlane.w - lift;
#endif
}
