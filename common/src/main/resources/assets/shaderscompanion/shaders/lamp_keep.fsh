#version 430 core

// A flashlight's beam out of the shadow map the shader loader's shadow step drew it into (LampView.keep), in ABZA Shader's
// layout: what is solid in the upper right quarter, glass left of it, water below it, and plants in the lower left one if the
// pack keeps them apart. Into the beam's tile of lamps_shadow and lamps_through, or of lamps_solid (API.md, "Lamps").

layout(binding = 0) uniform sampler2D u_Depth;
layout(binding = 1) uniform sampler2D u_Color;

uniform ivec3 u_Tile;   // its corner and its side, in pixels
uniform int u_Quarter;  // the side of a quarter of the shadow map, in pixels
uniform float u_Near;   // the beam's projection
uniform float u_Reach;
uniform int u_Solid;    // 1: what is solid alone, for lamps_solid; 0: the nearer of that and the plants

layout(location = 0) out uvec4 o_Through;

// The distance along the beam over its reach, 65535 where there is nothing
uint along(ivec2 texel) {
    float depth = texelFetch(u_Depth, texel, 0).r;
    if (depth >= 1.0) {
        return 65535u;
    }
    return uint(clamp(u_Near / (u_Reach - depth * (u_Reach - u_Near)), 0.0, 1.0) * 65534.0 + 0.5);
}

// As along, but the lowest bit is 0 where the player's own model stands, whose colour is black, and 1 elsewhere
uint caster(ivec2 texel) {
    uint share = along(texel);
    return share < 65535u && texelFetch(u_Color, texel, 0).r < 0.5 ? share & ~1u : share | 1u;
}

uvec4 bytes(vec4 color) {
    return uvec4(clamp(color, 0.0, 1.0) * 255.0 + 0.5);
}

void main() {
    ivec2 at = (ivec2(gl_FragCoord.xy) - u_Tile.xy) * u_Quarter / u_Tile.z;
    ivec2 glassAt = at + ivec2(0, u_Quarter);
    ivec2 waterAt = at + ivec2(u_Quarter, 0);

    uint solid = caster(at + u_Quarter);
    if (u_Solid == 0) {
        solid = min(solid, caster(at));
    }
    gl_FragDepth = float(solid) / 65535.0;

    uvec4 glass = bytes(texelFetch(u_Color, glassAt, 0));
    uvec4 water = bytes(texelFetch(u_Color, waterAt, 0));
    o_Through = uvec4(along(glassAt), glass.r | glass.g << 8, along(waterAt), glass.b | water.r << 8);
}
