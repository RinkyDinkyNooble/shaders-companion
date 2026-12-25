#version 430 core

// Distant entities into the far terrain's opaque layer: vertices collected from Minecraft's entity renderers after the
// last frame, relative to its camera (EntityVertices, which defines GLOWS, OVERLAY_SHIFT and RED_OVERLAY). Projected and
// jittered as far_terrain.vsh does. The hardware depth, not the one the pack reads, is pulled toward the camera by about
// the size of the far terrain's voxels at that distance: those round the ground up to their tops, and would cover what
// stands on it.

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec4 a_Color;
layout(location = 2) in vec2 a_TexCoord;
layout(location = 3) in uvec2 a_Light;   // block and sky light, 0 to 240
layout(location = 4) in vec3 a_Normal;   // world-space normal
layout(location = 5) in uvec2 a_Meta;    // y = GLOWS on glowing layers | the overlay's code << OVERLAY_SHIFT

uniform mat4 u_ViewProjection; // camera-relative positions to clip space
uniform vec3 u_Offset;         // from the camera the vertices were collected at to this frame's
uniform vec2 u_Jitter;         // added to clip-space x and y (times w)
uniform vec4 u_ViewZ;          // the view matrix's z row
uniform float u_K;             // the far terrain's level L is drawn from K * 2^L blocks on

out vec2 v_TexCoord;
out vec4 v_Color;
out vec2 v_Light;
out vec3 v_Normal;
out vec3 v_Position;
out float v_ViewZ;
out float v_Pull;
flat out float v_Glow;
flat out vec4 v_Overlay; // colour, and how far it covers the texture

// Minecraft's overlay texture: one red for a hurt mob, white up to 3/4 in 15 steps for a creeper or TNT about to explode
vec4 overlay(uint code) {
    return code == RED_OVERLAY ? vec4(1.0, 0.0, 0.0, 77.0 / 255.0) : vec4(1.0, 1.0, 1.0, float(code) * (0.75 / 15.0));
}

void main() {
    vec3 position = a_Position + u_Offset;
    float distance = length(position);
    float voxel = exp2(max(floor(log2(max(distance / u_K, 1.0))), 0.0));
    v_Pull = min(1.5 * voxel + 1.0, 0.5 * distance);
    v_TexCoord = a_TexCoord;
    v_Color = a_Color;
    v_Light = clamp(vec2(a_Light) / 240.0, 0.0, 1.0);
    v_Normal = a_Normal;
    v_Position = position;
    v_ViewZ = dot(u_ViewZ, vec4(position, 1.0));
    v_Glow = (a_Meta.y & GLOWS) != 0u ? 1.0 : 0.0;
    v_Overlay = overlay(a_Meta.y >> OVERLAY_SHIFT);
    gl_Position = u_ViewProjection * vec4(position, 1.0);
    gl_Position.xy += u_Jitter * gl_Position.w;
#ifndef LOG_DEPTH
    // Reverse Z with an infinite far plane: near / w
    gl_Position.z *= gl_Position.w / max(gl_Position.w - v_Pull, 0.5 * gl_Position.w);
#endif
}
