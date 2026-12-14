package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.gl.Gl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;

/** A texture of the game, by its name in Minecraft's texture manager, in the words of Minecraft 1.20.1 to 1.21.1. */
record GameTexture(ResourceLocation name) {
    static final GameTexture BLOCKS = new GameTexture(TextureAtlas.LOCATION_BLOCKS);

    /**
     * Its GL name, 0 when there is none to draw with. What was collected is a frame old, and a texture a mod made in memory
     * (a health bar, a name plate) may have been released since: asking the texture manager for it the usual way would try to
     * load it as a file, fail, and register the missing texture under its name. Only a texture that is registered, or that is
     * a file the game hasn't used yet, is there.
     */
    int glId() {
        TextureManager textures = Minecraft.getInstance().getTextureManager();
        AbstractTexture texture = textures.getTexture(this.name, null);
        if (texture == null) {
            if (Minecraft.getInstance().getResourceManager().getResource(this.name).isEmpty()) {
                return 0;
            }
            texture = textures.getTexture(this.name);
        }
        return Gl.textureId(texture);
    }

    /** Has the first texture unit filter the game's textures as they are meant to be: here each says so itself. */
    static void filterAsGame() {
    }
}
