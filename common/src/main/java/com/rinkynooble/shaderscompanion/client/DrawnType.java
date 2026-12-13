package com.rinkynooble.shaderscompanion.client;

/**
 * What the views keep of one of Minecraft's render types ({@link RenderTypeTextures#describe}): its name
 * ("entity_cutout_no_cull" ...), the texture it draws with and whether it draws triangles instead of quads.
 */
record DrawnType(String name, GameTexture texture, boolean triangles) {
    /** The name of both types a beacon's beam is drawn with: the beam, and the faint shell around it. */
    static final String BEAM = "beacon_beam";
}
