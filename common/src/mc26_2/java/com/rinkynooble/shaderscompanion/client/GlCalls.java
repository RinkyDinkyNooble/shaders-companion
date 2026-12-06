package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.textures.GpuTexture;

/**
 * Minecraft 26.2's GlStateManager, where every GL state call of {@link Gl} goes (since 26.2 the blend switch and the
 * colour mask are kept per draw buffer; 26.3 moves the class into com.mojang.renderpearl), and the GL name of one of
 * Minecraft's textures.
 */
final class GlCalls {
    /** The class whose private record of the GL state {@link Gl} compares with GL. */
    static final Class<?> STATE_MANAGER = GlStateManager.class;

    private GlCalls() {
    }

    /** The GL name of a GpuTexture; 0 for none (or one closed, or not an OpenGL one). */
    static int textureId(GpuTexture texture) {
        return texture instanceof GlTexture gl && !gl.isClosed() ? gl.glId() : 0;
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
    static void colorMask(int mask) {
        GlStateManager._colorMask(mask);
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
