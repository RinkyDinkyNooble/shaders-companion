package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.nio.IntBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL44C;

/**
 * The lattice's openness field (API.md, "Lattice", openness): baked ambient occlusion. Probes every half block in a
 * {@link #WIDTH}-block window centred on the section boundary nearest the camera, each with how open it is in six directions, traced through the
 * lattice's quarter-block shapes within {@link #REACH} blocks by a compute shader of the mod's own
 * ({@code lattice_open.csh}). A section's probes are baked when the section enters the window and again when the
 * shapes around it change (a stamp of the lattice's shape hashes of the section and its 26 neighbours), never because
 * the camera turned: the pack samples a field that holds still, with no noise and no history. Nearest sections first,
 * at most {@link #SECTIONS_PER_FRAME} a frame. Needs OpenGL 4.4 (or 4.3 with texture clearing).
 */
final class LatticeField {
    static final int MAGIC = 4243;
    static final int PROTOCOL = 1;
    /** Window width in blocks (and height); probes every half block, so the textures are twice as wide. */
    static final int WIDTH = 64;
    static final int PROBES = WIDTH * 2;
    /** How far the probes look, in blocks. */
    static final float REACH = 1.0F;
    static final String OPEN_A = "lattice_open_a";
    static final String OPEN_B = "lattice_open_b";
    private static final int SECTIONS = WIDTH / 16;
    private static final int SECTIONS_PER_FRAME = 4;

    private static boolean available;
    private static boolean checked;
    private static ComputePass.Program program;
    private static int openA;
    private static int openB;
    private static final RingWindow window = new RingWindow(SECTIONS, SECTIONS, SECTIONS);
    /** Per slot of the window: the lattice's stamp its section was baked for. */
    private static final long[] stamps = new long[window.cells()];

    private static final ComputePass pass = new ComputePass(2, 2);

    static int baked;
    static int waiting;
    static int ready;
    static String problem;

    private LatticeField() {
    }

    static int openA() {
        return openA;
    }

    static int openB() {
        return openB;
    }

    static boolean available() {
        if (!checked) {
            checked = true;
            if (!Gl.hasGl43() || !Gl.hasClearTexImage()) {
                problem = "needs OpenGL 4.4";
                ShadersCompanion.LOGGER.warn("Shaders Companion: the lattice's openness field is off: it needs OpenGL 4.4 or its extensions (the context reports {})",
                        Gl.versionString());
                return available = false;
            }
            try {
                program = new ComputePass.Program("lattice_open", "lattice_open.csh", "");
            } catch (RuntimeException e) {
                ShadersCompanion.LOGGER.error("Shaders Companion: the lattice's openness field is off", e);
                problem = "its shader failed (see the log)";
                return available = false;
            }
            available = true;
            reset();
        }
        return available;
    }

    private static int allocate() {
        return Texture3D.storage(GL11C.GL_RGBA8, PROBES, PROBES, PROBES, GL11C.GL_NEAREST, GL11C.GL_REPEAT);
    }

    /** A new world or lattice: every probe unknown (the textures created first when there are none). */
    static void reset() {
        if (!available) {
            return;
        }
        if (openA == 0) {
            openA = allocate();
            openB = allocate();
        }
        GL44C.glClearTexImage(openA, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (IntBuffer) null);
        GL44C.glClearTexImage(openB, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (IntBuffer) null);
        window.clear();
    }

    /** Deletes the field's textures (the lattice is unlinked); {@link #reset} creates them again. */
    static void release() {
        if (openA != 0) {
            Gl.deleteTexture(openA);
            Gl.deleteTexture(openB);
            openA = 0;
            openB = 0;
        }
    }

    /**
     * The section the window is centred on along an axis: the section boundary nearest the camera, so the window
     * reaches at least 24 blocks from the camera every way.
     */
    static int centre(int cameraBlock) {
        return Math.floorDiv(cameraBlock + 8, 16);
    }

    /** The window's lowest block on an axis, for its centre on that axis. */
    static int windowMin(int centre) {
        return (centre - SECTIONS / 2) * 16;
    }

    /**
     * Bakes the sections that need it, nearest first, after the lattice's own update this frame (render thread). GL
     * state touched here (program, active unit, 3D textures on units 0 and 1, image units 0 and 1) is put back.
     */
    static void update(int centreX, int centreY, int centreZ, int cameraX, int cameraY, int cameraZ) {
        baked = 0;
        waiting = 0;
        ready = 0;
        if (!available()) {
            return;
        }
        int dispatched = 0;
        for (int i = 0; i < window.cells(); i++) {
            int x = centreX + window.x(i);
            int y = centreY + window.y(i);
            int z = centreZ + window.z(i);
            long stamp = Lattice.neighbourhoodStamp(x, y, z, cameraX, cameraY, cameraZ);
            if (stamp == Long.MIN_VALUE) {
                // The lattice around it isn't read yet
                waiting++;
                continue;
            }
            int slot = window.find(x, y, z);
            if (slot >= 0 && stamps[slot] == stamp) {
                ready++;
                continue;
            }
            if (dispatched >= SECTIONS_PER_FRAME) {
                waiting++;
                continue;
            }
            if (dispatched == 0) {
                bind();
            }
            int parity = ((x * 32 >> 7) & 1) | ((y * 32 >> 7) & 1) << 1 | ((z * 32 >> 7) & 1) << 2;
            GL20C.glUniform3i(program.at("u_SectionMin"), x * 16, y * 16, z * 16);
            GL20C.glUniform1f(program.at("u_Tag"), (parity + 1) / 255.0F);
            GL43C.glDispatchCompute(PROBES / SECTIONS / 8, PROBES / SECTIONS / 8, PROBES / SECTIONS / 8);
            stamps[window.take(x, y, z)] = stamp;
            dispatched++;
            ready++;
        }
        if (dispatched > 0) {
            GL42C.glMemoryBarrier(GL42C.GL_TEXTURE_FETCH_BARRIER_BIT | GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            pass.stopTimer();
            pass.end();
        }
        baked = dispatched;
    }

    /** Binds the program, the lattice and the field for baking. */
    private static void bind() {
        pass.begin();
        ComputePass.textures(Lattice.cellsTexture(), Lattice.shapeTexture());
        ComputePass.image(0, openA, GL15C.GL_WRITE_ONLY, GL11C.GL_RGBA8);
        ComputePass.image(1, openB, GL15C.GL_WRITE_ONLY, GL11C.GL_RGBA8);
        GL20C.glUseProgram(program.id);
        GL20C.glUniform3i(program.at("u_LatticeMin"), Lattice.windowMinX(), Lattice.windowMinY(), Lattice.windowMinZ());
        GL20C.glUniform3i(program.at("u_LatticeSize"), Lattice.width(), Lattice.HEIGHT, Lattice.width());
        GL20C.glUniform1i(program.at("u_Log2Width"), Integer.numberOfTrailingZeros(Lattice.width()));
        GL20C.glUniform1i(program.at("u_ProbeMask"), PROBES - 1);
        GL20C.glUniform1f(program.at("u_Reach"), REACH);
        pass.startTimer();
    }

    /** For the status line. */
    static String status() {
        if (!available) {
            return "openness off (" + (problem == null ? "not started" : problem) + ")";
        }
        return String.format("openness %d of %d sections%s, %d baked last frame%s", ready, window.cells(),
                waiting > 0 ? " (" + waiting + " waiting)" : "", baked,
                pass.millis() == 0.0 ? "" : String.format(" (last bake %.2f ms GPU)", pass.millis()));
    }
}
