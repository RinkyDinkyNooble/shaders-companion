#version 330 core

// Entity vertices collected from Minecraft's entity renderers, relative to the camera (EntityVertices, which defines
// GLOWS, OVERLAY_SHIFT and RED_OVERLAY).
in vec3 a_Position;
in vec4 a_Color;
in vec2 a_TexCoord;
in uvec2 a_Light;   // block and sky light, 0 to 240
in vec3 a_Normal;   // world-space normal
in uvec2 a_Meta;    // x = data texture id field, y = GLOWS on glowing layers (eyes) | the overlay's code << OVERLAY_SHIFT

uniform mat4 u_ViewProjection;
uniform vec3 u_Camera; // the camera relative to the view's origin

out vec2 v_TexCoord;
out vec4 v_Color;
out vec2 v_Light;
out vec3 v_Normal;
out vec3 v_Position;
flat out uint v_Id;
flat out uint v_Glow;
flat out vec4 v_Overlay; // colour, and how far it covers the texture

// Minecraft's overlay texture: one red for a hurt mob, white up to 3/4 in 15 steps for a creeper or TNT about to explode
// (codes 0 to 15; 0 covers nothing)
vec4 overlay(uint code) {
    return code == RED_OVERLAY ? vec4(1.0, 0.0, 0.0, 77.0 / 255.0) : vec4(1.0, 1.0, 1.0, float(code) * (0.75 / 15.0));
}

void main() {
    v_TexCoord = a_TexCoord;
    v_Color = a_Color;
    v_Light = clamp(vec2(a_Light) / 240.0, 0.0, 1.0);
    v_Normal = a_Normal;
    vec3 position = a_Position + u_Camera;
    v_Position = position;
    v_Id = a_Meta.x;
    v_Glow = a_Meta.y & GLOWS;
    v_Overlay = overlay(a_Meta.y >> OVERLAY_SHIFT);
    gl_Position = u_ViewProjection * vec4(position, 1.0);
}
