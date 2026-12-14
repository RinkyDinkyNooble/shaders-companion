package com.rinkynooble.shaderscompanion.client.gl;

import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.lwjgl.opengl.GL11C;

/**
 * Minecraft 1.21.11's GlStateManager (in com.mojang.blaze3d.opengl since 1.21.5, without a record of the stencil state or
 * a getter for the active texture unit), where every GL state call of {@link Gl} goes, and the GL names of Minecraft's
 * textures (since 1.21.5 a texture or render target holds a GpuTexture, on OpenGL a GlTexture).
 */
final class GlCalls {
    /** The class whose private record of the GL state {@link Gl} compares with GL. */
    static final Class<?> STATE_MANAGER = GlStateManager.class;

    private GlCalls() {
    }

    /** The graphics backend the game runs on: always OpenGL before Minecraft 26.2. */
    static String backendName() {
        return "OpenGL";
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

    static void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        GlStateManager._colorMask(red, green, blue, alpha);
    }

    static void enableBlend() {
        GlStateManager._enableBlend();
    }

    static void disableBlend() {
        GlStateManager._disableBlend();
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
