package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.FarTextures;
import com.rinkynooble.shaderscompanion.client.Gl;
import com.rinkynooble.shaderscompanion.client.GpuMemory;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL42C;

/**
 * The two layers the far terrain is drawn into, as framebuffers over {@link FarTextures}' five textures and one 32-bit
 * float depth buffer of the mod's own that both share: the opaque layer (albedo, data, the far depth's r), then the
 * nearest translucent surface in front of it (its albedo and data, the far depth's g).
 * Render thread; the caller saves the GL state.
 */
final class FarLayers {
    private static final float[] NOTHING = {0.0F, 0.0F, 0.0F, 0.0F};

    private int opaque;
    private int translucent;
    private int depth;
    private int width;
    private int height;

    /** The layers at this size; throws when the graphics card has no room for them. */
    void ensure(int newWidth, int newHeight) {
        if (translucent != 0 && newWidth == width && newHeight == height) {
            return;
        }
        delete();
        GpuMemory.allocate("the distant land's picture", (FarTextures.LAYER_PIXEL_BYTES + 4) * newWidth * newHeight, () -> {
            FarTextures.ensureSize(newWidth, newHeight);
            depth = depthTexture(newWidth, newHeight);
        });
        opaque = framebuffer(FarTextures.albedo(), FarTextures.data(), "opaque");
        translucent = framebuffer(FarTextures.translucentAlbedo(), FarTextures.translucentData(), "translucent");
        width = newWidth;
        height = newHeight;
    }

    /** On texture unit 0, which the saved GL state puts back. */
    private static int depthTexture(int width, int height) {
        int id = GL11C.glGenTextures();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, id);
        GL42C.glTexStorage2D(GL11C.GL_TEXTURE_2D, 1, GL30C.GL_DEPTH_COMPONENT32F, width, height);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL13C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL13C.GL_CLAMP_TO_EDGE);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, 0);
        return id;
    }

    private int framebuffer(int albedo, int data, String name) {
        int id = GL30C.glGenFramebuffers();
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, id);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, albedo, 0);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT1, GL11C.GL_TEXTURE_2D, data, 0);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT2, GL11C.GL_TEXTURE_2D, FarTextures.depth(), 0);
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, depth, 0);
        GL20C.glDrawBuffers(new int[]{GL30C.GL_COLOR_ATTACHMENT0, GL30C.GL_COLOR_ATTACHMENT1, GL30C.GL_COLOR_ATTACHMENT2});
        int status = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
        if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
            GL30C.glDeleteFramebuffers(id);
            throw new IllegalStateException("far " + name + " layer framebuffer incomplete: 0x" + Integer.toHexString(status));
        }
        return id;
    }

    /**
     * Draws go into the opaque layer, cleared to nothing (the far depth to 1 in both channels, the farthest), with the
     * state for it: reverse Z through glClipControl, or else the logarithmic depth the fragment shader writes.
     */
    void beginOpaque() {
        boolean reverse = FarGl.hasClipControl();
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, opaque);
        Gl.viewport(0, 0, width, height);
        Gl.disableScissorTest();
        Gl.disableStencilTest();
        Gl.disableBlend();
        Gl.colorMask(true, true, true, true);
        Gl.depthMask(true);
        FarGl.depthZeroToOne();
        GL30C.glClearBufferfv(GL11C.GL_COLOR, 0, NOTHING);
        GL30C.glClearBufferfv(GL11C.GL_COLOR, 1, NOTHING);
        GL30C.glClearBufferfv(GL11C.GL_COLOR, 2, new float[]{1.0F, 1.0F, 0.0F, 0.0F});
        GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[]{reverse ? 0.0F : 1.0F});
        Gl.enableDepthTest();
        Gl.depthFunc(reverse ? GL11C.GL_GREATER : GL11C.GL_LESS);
        Gl.enableCull();
        GL11C.glCullFace(GL11C.GL_BACK);
        GL11C.glFrontFace(GL11C.GL_CCW);
        // The far depth's r only (colour masks are per draw buffer)
        GL30C.glColorMaski(2, true, false, false, false);
    }

    /**
     * Draws go into the translucent layer, cleared to nothing, over the opaque one's hardware depth: the nearest
     * translucent surface in front of the opaque one wins. The far depth's g only.
     */
    void beginTranslucent() {
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, translucent);
        GL30C.glClearBufferfv(GL11C.GL_COLOR, 0, NOTHING);
        GL30C.glClearBufferfv(GL11C.GL_COLOR, 1, NOTHING);
        GL30C.glColorMaski(2, false, true, false, false);
    }

    /** Frees the framebuffers and the depth buffer; the textures are FarTextures' ({@link FarTextures#release}). */
    void delete() {
        // Any of them can be missing after an error half way
        for (int id : new int[]{opaque, translucent}) {
            if (id != 0) {
                GL30C.glDeleteFramebuffers(id);
            }
        }
        if (depth != 0) {
            GL11C.glDeleteTextures(depth);
        }
        opaque = translucent = depth = 0;
        width = height = 0;
    }

    int width() {
        return width;
    }

    int height() {
        return height;
    }
}
