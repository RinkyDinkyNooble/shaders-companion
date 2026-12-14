package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.gl.Gl;
import org.lwjgl.opengl.ARBClipControl;
import org.lwjgl.opengl.ARBIndirectParameters;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.opengl.GL46C;
import org.lwjgl.opengl.GLCapabilities;

/**
 * What the far terrain uses of GL past OpenGL 4.3 and which way this graphics card has it, and the constants its
 * shaders share with the Java side. Render thread.
 */
final class FarGl {
    /** A DrawElementsIndirectCommand: count, instance count, first index, base vertex, base instance. */
    static final int COMMAND_BYTES = 20;
    /** For every far shader that reads the records ({@link FarGpuBuffers}) or selects from them. */
    static final String DEFINES = "#define RECORD_INTS " + FarGpuBuffers.RECORD_INTS + "\n#define CAVE_REACH " + FarRings.CAVE_REACH + ".0\n";

    private static boolean asked;
    private static String unsupported;
    private static boolean clipControl;
    private static boolean clipControlIsArb;
    private static boolean countFromGpu;
    private static boolean countIsArb;

    private FarGl() {
    }

    /** Why the far terrain can't be drawn on this graphics card, or null (asked of GL once). */
    static String unsupported() {
        if (!asked) {
            asked = true;
            if (Gl.hasGl43()) {
                GLCapabilities caps = GL.getCapabilities();
                clipControl = caps.OpenGL45 || caps.GL_ARB_clip_control;
                clipControlIsArb = !caps.OpenGL45;
                countFromGpu = caps.OpenGL46 || caps.GL_ARB_indirect_parameters;
                countIsArb = !caps.OpenGL46;
            } else {
                unsupported = "it needs OpenGL 4.3";
                ShadersCompanion.LOGGER.warn("Shaders Companion far terrain: off, it needs OpenGL 4.3 or its extensions (the context reports {})", Gl.versionString());
            }
        }
        return unsupported;
    }

    /** Whether the depth range can be 0 to 1, for a reverse depth buffer (glClipControl). */
    static boolean hasClipControl() {
        return clipControl;
    }

    /** glClipControl's depth mode (or its whole state, as read), where there is one. */
    static void clipControl(int origin, int depthMode) {
        if (!clipControl) {
            return;
        }
        if (clipControlIsArb) {
            ARBClipControl.glClipControl(origin, depthMode);
        } else {
            GL45C.glClipControl(origin, depthMode);
        }
    }

    static void depthZeroToOne() {
        clipControl(GL20C.GL_LOWER_LEFT, GL45C.GL_ZERO_TO_ONE);
    }

    static void depthMinusOneToOne() {
        clipControl(GL20C.GL_LOWER_LEFT, GL45C.GL_NEGATIVE_ONE_TO_ONE);
    }

    /** Whether a draw can take the number of its commands from a buffer (indirect parameters). */
    static boolean countFromGpu() {
        return countFromGpu;
    }

    /**
     * Draws the commands at an offset of the bound indirect buffer: as many as the bound parameter buffer says at
     * {@code count}, at most {@code most}; without {@link #countFromGpu} all of {@code most}, the unused ones being zero.
     */
    static void multiDraw(long offset, long count, int most) {
        if (!countFromGpu) {
            GL43C.glMultiDrawElementsIndirect(GL11C.GL_TRIANGLES, GL11C.GL_UNSIGNED_INT, offset, most, COMMAND_BYTES);
        } else if (countIsArb) {
            ARBIndirectParameters.glMultiDrawElementsIndirectCountARB(GL11C.GL_TRIANGLES, GL11C.GL_UNSIGNED_INT, offset, count, most, COMMAND_BYTES);
        } else {
            GL46C.glMultiDrawElementsIndirectCount(GL11C.GL_TRIANGLES, GL11C.GL_UNSIGNED_INT, offset, count, most, COMMAND_BYTES);
        }
    }

    /** What the log says about it. */
    static String describe() {
        return (clipControl ? "reverse Z (glClipControl)" : "logarithmic depth (no glClipControl)") + ", "
                + (countFromGpu ? "the draw count read from the GPU (indirect parameters)" : "a draw count from the last frames (no indirect parameters)");
    }
}
