package com.rinkynooble.shaderscompanion.client.gl;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import com.rinkynooble.shaderscompanion.client.game.Mc;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.lwjgl.opengl.GL11C;

/**
 * Minecraft 26.3's GlStateManager (in com.mojang.renderpearl since 26.3), where every GL state call of {@link Gl} goes
 * (the blend switch and the colour mask are kept per draw buffer, as in 26.2), and the GL name of one of
 * Minecraft's textures.
 */
final class GlCalls {
    /** The class whose private record of the GL state {@link Gl} compares with GL. */
    static final Class<?> STATE_MANAGER = GlStateManager.class;

    private GlCalls() {
    }

    /** The graphics backend the game runs on ("OpenGL" or "Vulkan"), or null before the device exists. */
    static String backendName() {
        return Mc.backendName();
    }

    /** The texture unit Minecraft's record says is active (GL_TEXTURE0 and up); -1 when it can't be read. */
    static int recordedActiveUnit() {
        return Gl.recordedActiveUnitField();
    }

    /** The GL name of a GpuTexture; 0 for none (or one closed, or not an OpenGL one). */
    private static int textureId(GpuTexture texture) {
        return texture instanceof GlTexture gl && !gl.isClosed() ? gl.glId() : 0;
    }

    /** The GL name of a texture in Minecraft's texture manager; 0 while it has none yet. */
    static int textureId(AbstractTexture texture) {
        try {
            return textureId(texture.getTexture());
        } catch (IllegalStateException e) {
            return 0;
        }
    }

    static int colorTextureId(RenderTarget target) {
        return textureId(target.getColorTexture());
    }

    static int depthTextureId(RenderTarget target) {
        return textureId(target.getDepthTexture());
    }

    /** Nothing: since 1.21.5 Minecraft's immediate drawing keeps no record of a bound vertex buffer. */
    static void invalidateBufferUploader() {
    }

    static int genTexture() {
        return GlStateManager._genTexture();
    }

    static void deleteTexture(int id) {
        GlStateManager._deleteTexture(id);
    }

    static void bindVertexArray(int array) {
        GlStateManager._glBindVertexArray(array);
    }

    static void bindBuffer(int target, int buffer) {
        GlStateManager._glBindBuffer(target, buffer);
    }

    static void pixelStore(int name, int value) {
        GlStateManager._pixelStore(name, value);
    }

    static void viewport(int x, int y, int width, int height) {
        GlStateManager._viewport(x, y, width, height);
    }

    static void scissorBox(int x, int y, int width, int height) {
        GlStateManager._scissorBox(x, y, width, height);
    }

    static void texParameter(int target, int name, int value) {
        GlStateManager._texParameter(target, name, value);
    }

    static void depthFunc(int func) {
        GlStateManager._depthFunc(func);
    }

    static void depthMask(boolean mask) {
        GlStateManager._depthMask(mask);
    }

    /** The colour mask of every draw buffer: one int, a bit per channel (red 1, green 2, blue 4, alpha 8). */
    static void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        GlStateManager._colorMask((red ? 1 : 0) | (green ? 2 : 0) | (blue ? 4 : 0) | (alpha ? 8 : 0));
    }

    /** The draw buffers GlStateManager keeps a blend switch for (its BLEND array). */
    private static final int DRAW_BUFFERS = 8;

    /** Blending on every draw buffer, as glEnable(GL_BLEND) is, with each buffer's record in step. */
    static void enableBlend() {
        for (int i = 0; i < DRAW_BUFFERS; i++) {
            GlStateManager._enableBlend(i);
        }
    }

    static void disableBlend() {
        for (int i = 0; i < DRAW_BUFFERS; i++) {
            GlStateManager._disableBlend(i);
        }
    }

    static void blendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        GlStateManager._blendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
    }

    static void enableDepthTest() {
        GlStateManager._enableDepthTest();
    }

    static void disableDepthTest() {
        GlStateManager._disableDepthTest();
    }

    static void enableCull() {
        GlStateManager._enableCull();
    }

    static void disableCull() {
        GlStateManager._disableCull();
    }

    static void enableScissorTest() {
        GlStateManager._enableScissorTest();
    }

    static void disableScissorTest() {
        GlStateManager._disableScissorTest();
    }

    // Since 1.21.5 GlStateManager keeps no record of the stencil state: straight to GL

    static void stencilFunc(int func, int ref, int mask) {
        GL11C.glStencilFunc(func, ref, mask);
    }

    static void stencilOp(int fail, int depthFail, int pass) {
        GL11C.glStencilOp(fail, depthFail, pass);
    }

    static void stencilMask(int mask) {
        GL11C.glStencilMask(mask);
    }

    static void bindTexture(int id) {
        GlStateManager._bindTexture(id);
    }

    static void activeTexture(int unit) {
        GlStateManager._activeTexture(unit);
    }

    static void useProgram(int id) {
        GlStateManager._glUseProgram(id);
    }

    static void bindFramebuffer(int target, int id) {
        GlStateManager._glBindFramebuffer(target, id);
    }
}
