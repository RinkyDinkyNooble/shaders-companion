package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.mixin.TextureManagerAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL33C;

/** A texture of the game, by its name in Minecraft's texture manager, in the words of Minecraft 1.21.11 and later. */
record GameTexture(Identifier name) {
    static final GameTexture BLOCKS = new GameTexture(TextureAtlas.LOCATION_BLOCKS);
    private static int sampler;

    /**
     * Its GL name, 0 when there is none to draw with. What was collected is a frame old, and a texture a mod made in memory
     * (a health bar, a name plate) may have been released since: asking the texture manager for it the usual way would try to
     * load it as a file, fail, and register the missing texture under its name. Only a texture that is registered, or that is
     * a file the game hasn't used yet, is there.
     */
    int glId() {
        TextureManager textures = Minecraft.getInstance().getTextureManager();
        AbstractTexture texture = ((TextureManagerAccessor) textures).shaderscompanion$byPath().get(this.name);
        if (texture == null) {
            if (Minecraft.getInstance().getResourceManager().getResource(this.name).isEmpty()) {
                return 0;
            }
            texture = textures.getTexture(this.name);
        }
        return Gl.textureId(texture);
    }

    /**
     * Has the first texture unit filter the game's textures as they are meant to be: nearest texels, the atlas's mipmaps
     * blended. Since 1.21.5 that lives in the sampler objects Minecraft binds as it draws, not in the textures, so the views
     * have one of their own (the caller's GlState puts the old one back).
     */
    static void filterAsGame() {
        if (sampler == 0) {
            sampler = GL33C.glGenSamplers();
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST_MIPMAP_LINEAR);
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_WRAP_S, GL11C.GL_REPEAT);
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_WRAP_T, GL11C.GL_REPEAT);
        }
        GL33C.glBindSampler(0, sampler);
    }
}
