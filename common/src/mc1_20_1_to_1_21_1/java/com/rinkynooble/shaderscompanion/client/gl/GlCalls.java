package com.rinkynooble.shaderscompanion.client.gl;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.BufferUploader;
import net.minecraft.client.renderer.texture.AbstractTexture;

/**
 * Minecraft's GlStateManager up to 1.21.1 (in com.mojang.blaze3d.platform, with a record of the stencil state and a
 * getter for the active texture unit), where every GL state call of {@link Gl} goes, and the GL names of Minecraft's
 * textures (each texture and render target has its own).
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

    /** The texture unit Minecraft's record says is active (GL_TEXTURE0 and up). */
    static int recordedActiveUnit() {
        return GlStateManager._getActiveTexture();
    }

    static int textureId(AbstractTexture texture) {
        return texture.getId();
    }

    static int colorTextureId(RenderTarget target) {
        return target.getColorTextureId();
    }

    static int depthTextureId(RenderTarget target) {
        return target.getDepthTextureId();
    }

    /** Forgets the vertex buffer Minecraft's immediate drawing believes is bound (up to 1.21.4 it keeps one). */
    static void invalidateBufferUploader() {
        BufferUploader.invalidate();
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

    static void stencilFunc(int func, int ref, int mask) {
        GlStateManager._stencilFunc(func, ref, mask);
    }

    static void stencilOp(int fail, int depthFail, int pass) {
        GlStateManager._stencilOp(fail, depthFail, pass);
    }

    static void stencilMask(int mask) {
        GlStateManager._stencilMask(mask);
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
