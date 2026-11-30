package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.opengl.GlStateManager;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import org.lwjgl.opengl.ARBInstancedArrays;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;

/**
 * GL binds that hold whatever Minecraft's record of the GL state says. GlStateManager skips a bind it believes is
 * already in place (the texture of each unit and the active unit; Iris adds the program and the framebuffers), so
 * once that record is out of step with GL (another mod's direct GL call, a texture deleted while bound) a bind made
 * through it can silently do nothing: an upload then lands in another texture, or one of this mod's textures stays
 * bound where the game expects its own. Each bind here goes through GlStateManager, which keeps its record right, and
 * then to GL itself. Every other GL state call of the mod goes through here too, to GlStateManager.
 */
public final class Gl {
    private static Object[] textureRecords;
    private static Field recordedBinding;
    private static boolean recordsLookedUp;
    private static Field recordedActiveUnit;
    private static boolean activeUnitLookedUp;
    private static boolean unitMismatchLogged;
    private static boolean textureMismatchLogged;
    /** Times the record and GL disagreed when this mod started drawing (shown in the status). */
    static int mismatches;

    private Gl() {
    }

    /**
     * Whether the OpenGL 4.3 parts the far terrain and the lattice's openness field use are there: compute shaders,
     * shader storage buffers, indirect multi draws, buffer clears, image load and store, and texture storage. Checked by
     * the functions and the extension, not only the version: Minecraft asks for a 3.2 core context, and NVIDIA's driver
     * then reports 3.2 while it has every later extension (NeoForge's early window asks for 4.6; on Fabric the game keeps
     * Minecraft's 3.2, and the version alone turned both off there). LWJGL loads a later core function on such a context
     * only where an extension has it under the same name; calling one it didn't load ends the game, so every function of
     * OpenGL 3.3 and later the mod calls is one of those, or has a fallback here ({@link #vertexAttribDivisor}).
     */
    public static boolean hasGl43() {
        GLCapabilities caps = GL.getCapabilities();
        return caps.OpenGL43 || caps.glDispatchCompute != 0L && caps.glMemoryBarrier != 0L && caps.glMultiDrawElementsIndirect != 0L
                && caps.glClearBufferData != 0L && caps.glClearBufferSubData != 0L && caps.glBindImageTexture != 0L && caps.glTexStorage2D != 0L
                && caps.glTexStorage3D != 0L && caps.glQueryCounter != 0L && caps.glGenSamplers != 0L && caps.GL_ARB_shader_storage_buffer_object
                && (caps.glVertexAttribDivisor != 0L || caps.glVertexAttribDivisorARB != 0L);
    }

    /** The context's OpenGL version as the driver reports it, for the log line of a feature that stays off. */
    public static String versionString() {
        String version = GL11C.glGetString(GL11C.GL_VERSION);
        return version == null ? "unknown" : version;
    }

    /** glVertexAttribDivisor (OpenGL 3.3), or the extension's own name for it on a context that reports 3.2. */
    public static void vertexAttribDivisor(int index, int divisor) {
        if (GL.getCapabilities().glVertexAttribDivisor != 0L) {
            GL33C.glVertexAttribDivisor(index, divisor);
        } else {
            ARBInstancedArrays.glVertexAttribDivisorARB(index, divisor);
        }
    }

    /** Whether glClearTexImage is there (OpenGL 4.4, or its extension). */
    public static boolean hasClearTexImage() {
        GLCapabilities caps = GL.getCapabilities();
        return caps.OpenGL44 || caps.GL_ARB_clear_texture;
    }

    // Minecraft's own textures as GL names (since 1.21.5 a texture or render target holds a GpuTexture, on OpenGL a GlTexture)

    /** The GL name of a GpuTexture; 0 for none (or one closed, or not an OpenGL one). */
    public static int textureId(com.mojang.blaze3d.textures.GpuTexture texture) {
        return texture instanceof com.mojang.blaze3d.opengl.GlTexture gl && !gl.isClosed() ? gl.glId() : 0;
    }

    /** The GL name of a texture in Minecraft's texture manager; 0 while it has none yet. */
    public static int textureId(net.minecraft.client.renderer.texture.AbstractTexture texture) {
        try {
            return textureId(texture.getTexture());
        } catch (IllegalStateException e) {
            return 0;
        }
    }

    /** The GL name of a render target's colour texture (0 for none). */
    public static int colorTextureId(com.mojang.blaze3d.pipeline.RenderTarget target) {
        return textureId(target.getColorTexture());
    }

    /** The GL name of a render target's depth texture (0 for none). */
    public static int depthTextureId(com.mojang.blaze3d.pipeline.RenderTarget target) {
        return textureId(target.getDepthTexture());
    }

    // Minecraft's GL state calls, all through here (GlStateManager moved and changed in 1.21.5; one file to port)

    public static void bindVertexArray(int array) {
        GlStateManager._glBindVertexArray(array);
    }

    public static void bindBuffer(int target, int buffer) {
        GlStateManager._glBindBuffer(target, buffer);
    }

    public static void pixelStore(int name, int value) {
        GlStateManager._pixelStore(name, value);
    }

    public static void viewport(int x, int y, int width, int height) {
        GlStateManager._viewport(x, y, width, height);
    }

    public static void scissorBox(int x, int y, int width, int height) {
        GlStateManager._scissorBox(x, y, width, height);
    }

    public static void texParameter(int target, int name, int value) {
        GlStateManager._texParameter(target, name, value);
    }

    public static void depthFunc(int func) {
        GlStateManager._depthFunc(func);
    }

    public static void depthMask(boolean mask) {
        GlStateManager._depthMask(mask);
    }

    public static void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        GlStateManager._colorMask(red, green, blue, alpha);
    }

    public static void enableBlend() {
        GlStateManager._enableBlend();
    }

    public static void disableBlend() {
        GlStateManager._disableBlend();
    }

    public static void blendFuncSeparate(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {
        GlStateManager._blendFuncSeparate(srcRgb, dstRgb, srcAlpha, dstAlpha);
    }

    public static void enableDepthTest() {
        GlStateManager._enableDepthTest();
    }

    public static void disableDepthTest() {
        GlStateManager._disableDepthTest();
    }

    public static void enableCull() {
        GlStateManager._enableCull();
    }

    public static void disableCull() {
        GlStateManager._disableCull();
    }

    public static void enableScissorTest() {
        GlStateManager._enableScissorTest();
    }

    public static void disableScissorTest() {
        GlStateManager._disableScissorTest();
    }

    // Minecraft 1.21.5 and later keep no record of the stencil state: straight to GL

    public static void enableStencilTest() {
        GL11C.glEnable(GL11C.GL_STENCIL_TEST);
    }

    public static void disableStencilTest() {
        GL11C.glDisable(GL11C.GL_STENCIL_TEST);
    }

    public static void stencilFunc(int func, int ref, int mask) {
        GL11C.glStencilFunc(func, ref, mask);
    }

    public static void stencilOp(int fail, int depthFail, int pass) {
        GL11C.glStencilOp(fail, depthFail, pass);
    }

    public static void stencilMask(int mask) {
        GL11C.glStencilMask(mask);
    }

    /** Binds a 2D texture on the active unit. */
    public static void bindTexture(int id) {
        GlStateManager._bindTexture(id);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, id);
    }

    /** Binds a 2D texture if it still exists (a mod may have deleted it since it was read), else none. */
    public static void bindTextureIfAlive(int id) {
        bindTexture(id != 0 && GL11C.glIsTexture(id) ? id : 0);
    }

    public static void activeTexture(int unit) {
        GlStateManager._activeTexture(unit);
        GL13C.glActiveTexture(unit);
    }

    public static void useProgram(int id) {
        GlStateManager._glUseProgram(id);
        GL20C.glUseProgram(id);
    }

    public static void bindFramebuffer(int target, int id) {
        GlStateManager._glBindFramebuffer(target, id);
        GL30C.glBindFramebuffer(target, id);
    }

    /**
     * Compares Minecraft's record with GL as this mod starts drawing: the active texture unit, then (with unit 0
     * active) unit 0's texture. A difference is another mod's doing; it is logged once of each kind, since it is the
     * state in which the game itself can draw with the wrong texture.
     */
    static void checkRecord(int activeUnit, int texture0) {
        int recordedUnit = recordedActiveUnit();
        if (recordedUnit >= 0 && recordedUnit != activeUnit) {
            mismatches++;
            if (!unitMismatchLogged) {
                unitMismatchLogged = true;
                ShadersCompanion.LOGGER.warn("Shaders Companion: texture unit {} was active while Minecraft's record said unit {}. "
                        + "Another mod changed it with a direct GL call; this mod draws with the real state and leaves both in step.",
                        activeUnit - GL13C.GL_TEXTURE0, recordedUnit - GL13C.GL_TEXTURE0);
            }
        }
        int recorded = recordedTexture0();
        if (recorded >= 0 && recorded != texture0) {
            mismatches++;
            if (!textureMismatchLogged) {
                textureMismatchLogged = true;
                ShadersCompanion.LOGGER.warn("Shaders Companion: texture {} was bound on unit 0 while Minecraft's record said {}. "
                        + "Another mod bound or deleted a texture with a direct GL call; this mod draws with the real state and leaves both in step.",
                        texture0, recorded);
            }
        }
    }

    /**
     * The texture unit Minecraft's record says is active (GL_TEXTURE0 and up); -1 when the record can't be read. Since
     * 1.21.5 GlStateManager has no getter for it, only its private field (activeTexture, the unit's index), whose name the
     * class keeps in every mapping (it is one of the classes Mojang never obfuscates).
     */
    private static int recordedActiveUnit() {
        if (!activeUnitLookedUp) {
            activeUnitLookedUp = true;
            try {
                Field field = GlStateManager.class.getDeclaredField("activeTexture");
                field.setAccessible(true);
                recordedActiveUnit = field;
            } catch (RuntimeException | ReflectiveOperationException e) {
                recordedActiveUnit = null;
            }
        }
        if (recordedActiveUnit == null) {
            return -1;
        }
        try {
            return GL13C.GL_TEXTURE0 + recordedActiveUnit.getInt(null);
        } catch (IllegalAccessException e) {
            return -1;
        }
    }

    /** The texture Minecraft's record holds for unit 0; -1 when it holds none, or the record can't be read. */
    private static int recordedTexture0() {
        if (!recordsLookedUp) {
            recordsLookedUp = true;
            try {
                // GlStateManager's one static array: its texture units' records (TEXTURES)
                Field textures = null;
                for (Field field : GlStateManager.class.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) && field.getType().isArray()) {
                        textures = field;
                    }
                }
                textures.setAccessible(true);
                Object array = textures.get(null);
                Object[] records = new Object[Array.getLength(array)];
                for (int i = 0; i < records.length; i++) {
                    records[i] = Array.get(array, i);
                }
                // A texture unit's record holds one int, its bound texture. Both found by their shape: the record's names
                // are Mojang's on NeoForge and Fabric's intermediary ones on Fabric
                Field binding = null;
                for (Field field : records[0].getClass().getDeclaredFields()) {
                    if (!java.lang.reflect.Modifier.isStatic(field.getModifiers()) && field.getType() == int.class) {
                        binding = field;
                    }
                }
                binding.setAccessible(true);
                recordedBinding = binding;
                textureRecords = records;
            } catch (RuntimeException | ReflectiveOperationException e) {
                textureRecords = null;
            }
        }
        if (textureRecords == null) {
            return -1;
        }
        try {
            return recordedBinding.getInt(textureRecords[0]);
        } catch (IllegalAccessException e) {
            return -1;
        }
    }
}
