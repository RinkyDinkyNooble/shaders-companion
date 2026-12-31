#version 330 core

// Sodium 0.8 chunk vertices in Iris 1.8's extended layout (decoded as Iris's own Sodium transformer does). Iris adds
// only the attributes the shader pack's programs use; a missing one reads its constant (ViewRenderer), and without a
// normal (u_HasNormal 0) the fragment shader works it out from the surface.
in uvec2 a_Position;     // xyz position, 20 bits each, split into high and low 10 bits
in vec4 a_Color;         // tint and shade
in uvec2 a_TexCoord;     // atlas coordinate, 15 bits (the top bit says which way it was nudged toward the quad's centre)
in uvec4 a_LightAndData; // block and sky light (0 to 240), the tangent's sign, local section index
in uint a_Normal;        // face normal, octahedral 24 bits (the top byte is the tangent)
in uint a_BlockId;       // (block.properties id + 1) << 1 | render type bit (0: not listed)
in vec4 a_MidBlock;      // w = the block's own light level, 0 to 15

uniform mat4 u_ViewProjection;
uniform vec3 u_RegionOffset; // region origin minus the view's origin
uniform int u_HasNormal;

out vec2 v_TexCoord;
out vec4 v_Color;
out vec2 v_Light;
out vec3 v_Normal;
out vec3 v_Position;
flat out float v_BlockId;
flat out float v_Emission;

vec2 signNotZero(vec2 v) {
    return vec2(v.x >= 0.0 ? 1.0 : -1.0, v.y >= 0.0 ? 1.0 : -1.0);
}

vec3 decodeOct24(uint bits) {
    int sx = int(bits);
    vec2 e = vec2((sx << 8) >> 20, (sx << 20) >> 20) * (1.0 / 2047.0);
    vec3 v = vec3(e, 1.0 - abs(e.x) - abs(e.y));
    v.xy = (v.z >= 0.0) ? v.xy : (1.0 - abs(v.yx)) * signNotZero(v.xy);
    return normalize(v);
}

void main() {
    uvec3 hi = (uvec3(a_Position.x) >> uvec3(0u, 10u, 20u)) & 0x3FFu;
    uvec3 lo = (uvec3(a_Position.y) >> uvec3(0u, 10u, 20u)) & 0x3FFu;
    uint drawId = a_LightAndData.w;
    vec3 sectionOffset = vec3((uvec3(drawId) >> uvec3(5u, 0u, 2u)) & uvec3(7u, 3u, 7u)) * 16.0;
    vec3 position = vec3((hi << 10u) | lo) * (32.0 / 1048576.0) - 8.0 + u_RegionOffset + sectionOffset;

    v_TexCoord = vec2(a_TexCoord & 0x7FFFu) * (1.0 / 32768.0);
    v_Color = a_Color;
    v_Light = clamp(vec2(a_LightAndData.xy) / 240.0, 0.0, 1.0);
    v_Normal = u_HasNormal != 0 ? decodeOct24(a_Normal) : vec3(0.0);
    v_Position = position;
    v_BlockId = float(int(a_BlockId >> 1u) - 1);
    v_Emission = clamp(a_MidBlock.w / 15.0, 0.0, 1.0);

    gl_Position = u_ViewProjection * vec4(position, 1.0);
#ifdef LAMP_PLANTS
    // (without normals in the vertices a block without an id is no plant)
    if (leftOut(int(a_BlockId >> 1u) - 1, v_Normal)) {
        gl_Position = vec4(2.0, 0.0, 0.0, 1.0); // all four corners of the quad in one place outside the view
    }
#endif
}
