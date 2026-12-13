package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.nio.IntBuffer;
import java.util.Arrays;
import net.minecraft.core.SectionPos;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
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
    private static final long NONE = Long.MIN_VALUE;

    private static boolean available;
    private static boolean checked;
    private static ComputePass.Program program;
    private static int openA;
    private static int openB;
    private static final long[] slotSection = new long[SECTIONS * SECTIONS * SECTIONS];
    private static final long[] slotStamp = new long[SECTIONS * SECTIONS * SECTIONS];
    /** Section offsets from the camera's section covering the window, nearest first. */
    private static final int[] offsets = nearestFirst(SECTIONS / 2, SECTIONS / 2, SECTIONS / 2);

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
        int texture = GL11C.glGenTextures();
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
        GL42C.glTexStorage3D(GL12C.GL_TEXTURE_3D, 1, GL11C.GL_RGBA8, PROBES, PROBES, PROBES);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        return texture;
    }

    /** A new world or lattice: every probe unknown (the textures created first when there are none). */
    static void reset() {
        if (!available) {
            return;
        }
        if (openA == 0) {
            int previous = GL11C.glGetInteger(GL12C.GL_TEXTURE_BINDING_3D);
            openA = allocate();
            openB = allocate();
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, previous);
        }
        GL44C.glClearTexImage(openA, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (IntBuffer) null);
        GL44C.glClearTexImage(openB, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (IntBuffer) null);
        Arrays.fill(slotSection, NONE);
        Arrays.fill(slotStamp, 0L);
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
        for (int i = 0; i < offsets.length; i += 3) {
            int x = centreX + offsets[i];
            int y = centreY + offsets[i + 1];
            int z = centreZ + offsets[i + 2];
            int slot = (Math.floorMod(y, SECTIONS) * SECTIONS + Math.floorMod(z, SECTIONS)) * SECTIONS + Math.floorMod(x, SECTIONS);
            long stamp = Lattice.neighbourhoodStamp(x, y, z, cameraX, cameraY, cameraZ);
            long key = SectionPos.asLong(x, y, z);
            if (stamp == NONE) {
                // The lattice around it isn't read yet
                waiting++;
                continue;
            }
            if (slotSection[slot] == key && slotStamp[slot] == stamp) {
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
            slotSection[slot] = key;
            slotStamp[slot] = stamp;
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
        return String.format("openness %d of %d sections%s, %d baked last frame%s", ready, offsets.length / 3,
                waiting > 0 ? " (" + waiting + " waiting)" : "", baked,
                pass.millis() == 0.0 ? "" : String.format(" (last bake %.2f ms GPU)", pass.millis()));
    }

    /**
     * Section offsets from the section the window is centred on, -half to half - 1 on each axis, nearest first (x, y, z
     * per entry; sections at the same distance keep the order of a loop over y, then z, then x). The lattice's window
     * uses it too.
     */
    static int[] nearestFirst(int halfX, int halfY, int halfZ) {
        Integer[] order = new Integer[8 * halfX * halfY * halfZ];
        int[] all = new int[order.length * 3];
        int n = 0;
        for (int y = -halfY; y < halfY; y++) {
            for (int z = -halfZ; z < halfZ; z++) {
                for (int x = -halfX; x < halfX; x++) {
                    all[n * 3] = x;
                    all[n * 3 + 1] = y;
                    all[n * 3 + 2] = z;
                    order[n] = n;
                    n++;
                }
            }
        }
        // Arrays.sort on objects is stable
        Arrays.sort(order, (a, b) -> Integer.compare(distance(all, a), distance(all, b)));
        int[] sorted = new int[all.length];
        for (int i = 0; i < order.length; i++) {
            System.arraycopy(all, order[i] * 3, sorted, i * 3, 3);
        }
        return sorted;
    }

    private static int distance(int[] all, int i) {
        // Section centres from the window's centre, doubled to stay whole
        int x = all[i * 3] * 2 + 1;
        int y = all[i * 3 + 1] * 2 + 1;
        int z = all[i * 3 + 2] * 2 + 1;
        return x * x + y * y + z * z;
    }
}
