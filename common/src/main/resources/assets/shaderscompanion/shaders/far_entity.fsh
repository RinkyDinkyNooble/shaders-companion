#version 430 core

// Distant entities' fragments into the far terrain's opaque layer (API.md, "Far terrain"), as far_terrain.fsh writes them.
// Entity textures have no smaller versions of themselves, and a whole arm can lie in one pixel: the texels a pixel covers
// are averaged here, up to 4 x 4 of them, or the colour would flicker with every step.

in vec2 v_TexCoord;
in vec4 v_Color;
in vec2 v_Light;
in vec3 v_Normal;
in vec3 v_Position;
in float v_ViewZ;
in float v_Pull;
flat in float v_Glow;
flat in vec4 v_Overlay;

uniform sampler2D u_Texture;
uniform float u_LogDepth;   // 1 / log2(far / near)
uniform float u_Near;
uniform vec2 u_DepthMapping; // the protocol's depth from the view-space z
uniform float u_FarNear;     // nearer than this the protocol's depth is 0

layout(location = 0) out vec4 outAlbedo;
layout(location = 1) out vec4 outData;
layout(location = 2) out vec4 outDepth;

vec2 octEncode(vec3 n) {
    n /= abs(n.x) + abs(n.y) + abs(n.z);
    vec2 e = n.z >= 0.0 ? n.xy : (1.0 - abs(n.yx)) * vec2(n.x >= 0.0 ? 1.0 : -1.0, n.y >= 0.0 ? 1.0 : -1.0);
    return e * 0.5 + 0.5;
}

float pack88(float hi, float lo) {
    return (round(clamp(hi, 0.0, 1.0) * 255.0) * 256.0 + round(clamp(lo, 0.0, 1.0) * 255.0)) / 65535.0;
}

// The texture over the pixel: its colour where it isn't see-through, and how much of the pixel that is
vec4 covered(vec2 dx, vec2 dy) {
    vec2 size = vec2(textureSize(u_Texture, 0));
    int n = clamp(int(ceil(max(length(dx * size), length(dy * size)))), 1, 4);
    vec3 colour = vec3(0.0);
    float alpha = 0.0;
    for (int y = 0; y < n; y++) {
        for (int x = 0; x < n; x++) {
            vec2 at = (vec2(x, y) + 0.5) / float(n) - 0.5;
            vec4 texel = textureLod(u_Texture, v_TexCoord + dx * at.x + dy * at.y, 0.0);
            colour += texel.rgb * texel.a;
            alpha += texel.a;
        }
    }
    return vec4(colour / max(alpha, 1e-4), alpha / float(n * n));
}

void main() {
    vec4 texel = covered(dFdx(v_TexCoord), dFdy(v_TexCoord)) * v_Color;
    // One surface a pixel: what is more see-through than not (a canopy, a hat's empty layer) isn't there
    if (texel.a < 0.4) {
        discard;
    }
    texel.rgb = mix(texel.rgb, v_Overlay.rgb, v_Overlay.a);
    vec3 normal = length(v_Normal) > 0.01 ? normalize(v_Normal) : vec3(0.0, 1.0, 0.0);
    // Faces drawn from behind (entity models aren't culled) take the side facing the camera
    if (dot(normal, v_Position) > 0.0) {
        normal = -normal;
    }
    vec2 oct = octEncode(normal);
#ifdef LOG_DEPTH
    gl_FragDepth = clamp(log2(max(length(v_Position) - v_Pull, u_Near) / u_Near) * u_LogDepth, 0.0, 1.0);
#endif
    float w = -v_ViewZ;
    float depth = w < u_FarNear ? 0.0 : min(0.5 + 0.5 * (u_DepthMapping.x - u_DepthMapping.y / w), 0.99999994);
    outAlbedo = vec4(texel.rgb, 1.0);
    // Normal, light, no block, and full light of its own for what glows
    outData = vec4(pack88(oct.x, oct.y), pack88(v_Light.x, v_Light.y), 0.0, v_Glow);
    outDepth = vec4(depth, depth, 0.0, 1.0);
}
