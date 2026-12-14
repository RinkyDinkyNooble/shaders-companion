package com.rinkynooble.shaderscompanion.client.view;

/**
 * What the views keep of one of Minecraft's render types ({@link RenderTypeTextures#describe}).
 *
 * @param name      "entity_cutout_no_cull" ...
 * @param texture   the texture it draws with
 * @param triangles it draws triangles instead of quads
 * @param overlay   its vertices have a place in the overlay texture (a hurt mob's red): the blocks' have none, and what a
 *                  renderer says there the game ignores
 */
record DrawnType(String name, GameTexture texture, boolean triangles, boolean overlay) {
    /** The name of both types a beacon's beam is drawn with: the beam, and the faint shell around it. */
    static final String BEAM = "beacon_beam";
}
