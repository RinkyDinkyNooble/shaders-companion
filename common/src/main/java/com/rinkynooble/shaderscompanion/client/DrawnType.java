package com.rinkynooble.shaderscompanion.client;

/**
 * What the views keep of one of Minecraft's render types ({@link RenderTypeTextures#describe}): its name
 * ("entity_cutout_no_cull" ...), the texture it draws with and whether it draws triangles instead of quads.
 */
record DrawnType(String name, GameTexture texture, boolean triangles) {
}
