package com.rinkynooble.shaderscompanion.client.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import com.rinkynooble.shaderscompanion.client.gl.GlState;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * A copy of one of the mod's RGBA8 textures that Minecraft's GUI can draw (the debug view's pictures, {@link HudCanvas}).
 * Since 1.21.5 the GUI draws a texture registered in the texture manager through its GpuTexture, which the mod's own
 * GL textures don't have; so the debug view copies them into a GpuTexture of the same size each frame it is shown (a
 * framebuffer blit, render thread only). Nothing here runs unless the debug view is on.
 */
final class OverlayTexture extends AbstractTexture {
    private static final Map<CompanionTexture, OverlayTexture> copies = new IdentityHashMap<>();

    final Identifier id;
    private boolean registered;
    private int width;
    private int height;
    private int readFramebuffer;
    private int drawFramebuffer;

    private OverlayTexture(String path) {
        this.id = Identifier.fromNamespaceAndPath(ShadersCompanion.MOD_ID, path);
    }

    /** The GUI's copy of one of the mod's textures. */
    static OverlayTexture of(CompanionTexture texture) {
        return copies.computeIfAbsent(texture, t -> new OverlayTexture("overlay/" + copies.size()));
    }

    /** Copies the source texture (RGBA8, its whole first level) in, making the copy its size first; false when there is none yet. */
    boolean copyFrom(CompanionTexture source) {
        int w = source.width();
        int h = source.height();
        if (w <= 0 || h <= 0) {
            return false;
        }
        if (this.texture == null || w != this.width || h != this.height) {
            this.close();
            GpuDevice device = RenderSystem.getDevice();
            this.texture = device.createTexture(() -> this.id.toString(), GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    GpuFormat.RGBA8_UNORM, w, h, 1, 1);
            this.textureView = device.createTextureView(this.texture);
            this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
            this.width = w;
            this.height = h;
        }
        if (!this.registered) {
            this.registered = true;
            Minecraft.getInstance().getTextureManager().register(this.id, this);
        }
        if (this.readFramebuffer == 0) {
            this.readFramebuffer = GL30C.glGenFramebuffers();
            this.drawFramebuffer = GL30C.glGenFramebuffers();
        }
        GlState state = GlState.capture();
        try {
            Gl.bindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, this.readFramebuffer);
            GL30C.glFramebufferTexture2D(GL30C.GL_READ_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, source.glId(), 0);
            Gl.bindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, this.drawFramebuffer);
            GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, ((GlTexture) this.texture).glId(), 0);
            Gl.disableScissorTest();
            GL30C.glBlitFramebuffer(0, 0, w, h, 0, 0, w, h, GL11C.GL_COLOR_BUFFER_BIT, GL11C.GL_NEAREST);
        } finally {
            state.restore();
        }
        return true;
    }
}
