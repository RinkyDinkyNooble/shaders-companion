package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import org.lwjgl.opengl.ARBInstancedArrays;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GLCapabilities;

/**
 * GL binds that hold whatever Minecraft's record of the GL state says. GlStateManager skips a bind it believes is
 * already in place (the texture of each unit and the active unit; Oculus adds the program and the framebuffers), so
 * once that record is out of step with GL (another mod's direct GL call, a texture deleted while bound) a bind made
 * through it can silently do nothing: an upload then lands in another texture, or one of this mod's textures stays
 * bound where the game expects its own. Each bind here goes through GlStateManager, which keeps its record right, and
 * then to GL itself.
 */
public final class Gl {
    private static Object[] textureRecords;
    private static Field recordedBinding;
    private static boolean recordsLookedUp;
    private static boolean unitMismatchLogged;
    private static boolean textureMismatchLogged;
    /** Times the record and GL disagreed when this mod started drawing (shown in the status). */
    static int mismatches;

    private Gl() {
    }

    /**
     * Whether the OpenGL 4.3 parts the far terrain and the lattice's openness field use are there: compute shaders,
     * shader storage buffers, indirect multi draws, buffer clears, image load and store, texture storage, and the timer
     * queries and samplers they use with them. Checked by the functions and the extension, not only the version: with
     * {@code earlyWindowControl = false} in Forge's {@code config/fml.toml} the game keeps Minecraft's own request for a
     * 3.2 core context (Forge's early window asks for 4.6), and NVIDIA's driver then reports 3.2 while it has every later
     * extension. LWJGL loads a later core function on such a context only where an extension has it under the same name;
     * calling one it didn't load ends the game, so every function of OpenGL 3.3 and later the mod calls is one of those,
     * or has a fallback here ({@link #vertexAttribDivisor}). On a 4.3 context this is the version check alone.
     */
    public static boolean hasGl43() {
        GLCapabilities caps = GL.getCapabilities();
        return caps.OpenGL43 || caps.glDispatchCompute != 0L && caps.glMemoryBarrier != 0L && caps.glMultiDrawElementsIndirect != 0L
                && caps.glClearBufferData != 0L && caps.glClearBufferSubData != 0L && caps.glBindImageTexture != 0L && caps.glTexStorage2D != 0L
                && caps.glTexStorage3D != 0L && caps.glQueryCounter != 0L && caps.glGenSamplers != 0L && caps.GL_ARB_shader_storage_buffer_object
                && (caps.glVertexAttribDivisor != 0L || caps.glVertexAttribDivisorARB != 0L);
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

    /** The context's OpenGL version as the driver reports it, for the log line of a feature that stays off. */
    public static String versionString() {
        String version = GL11C.glGetString(GL11C.GL_VERSION);
        return version == null ? "unknown" : version;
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
        int recordedUnit = GlStateManager._getActiveTexture();
        if (recordedUnit != activeUnit) {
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

    /** The texture Minecraft's record holds for unit 0; -1 when it holds none, or the record can't be read. */
    private static int recordedTexture0() {
        if (!recordsLookedUp) {
            recordsLookedUp = true;
            try {
                Field textures = GlStateManager.class.getDeclaredField("TEXTURES");
                textures.setAccessible(true);
                Object array = textures.get(null);
                Object[] records = new Object[Array.getLength(array)];
                for (int i = 0; i < records.length; i++) {
                    records[i] = Array.get(array, i);
                }
                recordedBinding = ObfuscationReflectionHelper.findField(records[0].getClass(), "f_84801_");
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
