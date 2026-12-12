package com.rinkynooble.shaderscompanion.client;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import net.minecraft.core.SectionPos;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.system.MemoryUtil;

/**
 * The fog's near field (API.md, "Fog", {@code fog_near}): a texel per block in a window of up to {@link #MAX_WIDTH} x
 * {@link #HEIGHT} x {@link #MAX_WIDTH} blocks around the camera, made from the lattice by a compute shader of the mod's own
 * ({@code fog_near.csh}): sky light, lamp light, how much outside air reaches the block, and whether it holds air at all.
 * It belongs to the world: a texel changes when blocks or light near it do, never because the camera moved or turned, so
 * fog read from it is the same from inside a cave and from in front of it. A changed section and its neighbours get
 * {@link #PASSES} passes, one a frame at most, so fog takes a fraction of a second to come in through an opened door.
 */
final class FogNear {
    static final String NAME = "fog_near";
    static final int MAX_WIDTH = 128;
    static final int HEIGHT = 128;
    /** Passes after a change: outside air reaches 16 blocks in, and what a closed door cut off takes as many to go. */
    private static final int PASSES = 24;
    private static final int FIRST_PER_FRAME = 64;
    private static final int PASSES_PER_FRAME = 48;
    private static final long NONE = Long.MIN_VALUE;

    private static boolean checked;
    private static boolean available;
    static String problem;
    private static int program;
    private static int uSectionMin;
    private static int uLatticeMin;
    private static int uLatticeSize;
    private static int uLog2Width;
    private static int uNearMin;
    private static int uNearSize;
    private static int uFirst;

    private static int texture;
    private static int width;
    private static int sections;
    private static int minX;
    private static int minY;
    private static int minZ;
    private static final int SECTIONS_Y = HEIGHT / 16;
    private static long[] slotSection = new long[0];
    private static int[] slotPasses = new int[0];
    private static int[] offsets = new int[0];
    private static int cursor;

    // GPU time of the passes, from timestamps read a few frames later
    private static final int[] queries = new int[8];
    private static final boolean[] pending = new boolean[4];
    private static int nextQuery;
    private static double gpuMillis;
    private static double gpuMillisMost;
    private static int ready;
    private static int dispatched;

    private FogNear() {
    }

    /** At startup (render thread): one texel of open air, so a pack that binds it early reads something sane. */
    static void register() {
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            texture = GL11C.glGenTextures();
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
            ByteBuffer open = MemoryUtil.memAlloc(4);
            try {
                open.put((byte) -1).put((byte) 0).put((byte) -1).put((byte) -1).flip();
                GL12C.glTexImage3D(GL12C.GL_TEXTURE_3D, 0, GL11C.GL_RGBA8, 1, 1, 1, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, open);
            } finally {
                MemoryUtil.memFree(open);
            }
            parameters();
        }
    }

    private static void parameters() {
        for (int name : new int[]{GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_TEXTURE_MAG_FILTER}) {
            GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, name, GL11C.GL_LINEAR);
        }
        for (int name : new int[]{GL11C.GL_TEXTURE_WRAP_S, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_TEXTURE_WRAP_R}) {
            GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, name, GL11C.GL_REPEAT);
        }
        GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
    }

    static int texture() {
        return texture;
    }

    /** The window's width in blocks while the field is kept, else 0. */
    static int width() {
        return width;
    }

    /** The window's lowest block, as of the last update. */
    static int minX() {
        return minX;
    }

    static int minY() {
        return minY;
    }

    static int minZ() {
        return minZ;
    }

    private static boolean available() {
        if (checked) {
            return available;
        }
        checked = true;
        if (!Gl.hasGl43() || !Gl.hasClearTexImage()) {
            problem = "needs OpenGL 4.4";
            ShadersCompanion.LOGGER.warn("Shaders Companion: the fog's near field is off: it needs OpenGL 4.4 or its extensions (the context reports {})",
                    Gl.versionString());
            return false;
        }
        try {
            program = Shaders.link("fog_near", Shaders.compile(GL43C.GL_COMPUTE_SHADER, "fog_near.csh"));
        } catch (RuntimeException e) {
            ShadersCompanion.LOGGER.error("Shaders Companion: the fog's near field is off", e);
            problem = "its shader failed (see the log)";
            return false;
        }
        uSectionMin = GL20C.glGetUniformLocation(program, "u_SectionMin");
        uLatticeMin = GL20C.glGetUniformLocation(program, "u_LatticeMin");
        uLatticeSize = GL20C.glGetUniformLocation(program, "u_LatticeSize");
        uLog2Width = GL20C.glGetUniformLocation(program, "u_Log2Width");
        uNearMin = GL20C.glGetUniformLocation(program, "u_NearMin");
        uNearSize = GL20C.glGetUniformLocation(program, "u_NearSize");
        uFirst = GL20C.glGetUniformLocation(program, "u_First");
        GL15C.glGenQueries(queries);
        return available = true;
    }

    /** The lattice starts over (a new world, another size): so does the field. */
    static void reset() {
        Arrays.fill(slotSection, NONE);
        Arrays.fill(slotPasses, 0);
    }

    /** Not read any more: the window goes, its video memory with it. */
    static void release() {
        if (width != 0) {
            width = 0;
            slotSection = new long[0];
            slotPasses = new int[0];
            Gl.deleteTexture(texture);
            register();
        }
    }

    /** The lattice uploaded a section whose blocks or light changed: it and what lies around it settle again. */
    static void sectionChanged(int x, int y, int z) {
        if (width == 0) {
            return;
        }
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int slot = slot(x + dx, y + dy, z + dz);
                    if (slotSection[slot] == SectionPos.asLong(x + dx, y + dy, z + dz)) {
                        slotPasses[slot] = PASSES;
                    }
                }
            }
        }
    }

    private static int slot(int x, int y, int z) {
        return (Math.floorMod(y, SECTIONS_Y) * sections + Math.floorMod(z, sections)) * sections + Math.floorMod(x, sections);
    }

    private static void allocate(int newWidth) {
        width = newWidth;
        sections = width / 16;
        slotSection = new long[sections * sections * SECTIONS_Y];
        slotPasses = new int[slotSection.length];
        offsets = LatticeField.nearestFirst(sections / 2, SECTIONS_Y / 2, sections / 2);
        cursor = 0;
        reset();
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            // (Storage of its own: an image binding needs the texture complete)
            GL11C.glDeleteTextures(texture);
            texture = GL11C.glGenTextures();
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
            GL42C.glTexStorage3D(GL12C.GL_TEXTURE_3D, 1, GL11C.GL_RGBA8, width, HEIGHT, width);
            parameters();
        }
        ByteBuffer open = MemoryUtil.memAlloc(4);
        try {
            open.put((byte) -1).put((byte) 0).put((byte) -1).put((byte) -1).flip();
            GL44C.glClearTexImage(texture, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, open);
        } finally {
            MemoryUtil.memFree(open);
        }
    }

    /**
     * Each frame after the lattice's update (render thread), with the camera's section: first passes for sections new in
     * the window, nearest first, then passes for those still settling, in turn. False while there is no field to read.
     */
    static boolean update(int cameraX, int cameraY, int cameraZ) {
        dispatched = 0;
        if (!Lattice.kept() || !available()) {
            return false;
        }
        int wanted = Math.min(MAX_WIDTH, Lattice.width());
        if (wanted != width) {
            allocate(wanted);
        }
        minX = (cameraX - sections / 2) * 16;
        minY = (cameraY - SECTIONS_Y / 2) * 16;
        minZ = (cameraZ - sections / 2) * 16;
        readTimer();
        int[] saved = null;
        int first = 0;
        int count = offsets.length / 3;
        ready = 0;
        for (int i = 0; i < count; i++) {
            int x = cameraX + offsets[i * 3];
            int y = cameraY + offsets[i * 3 + 1];
            int z = cameraZ + offsets[i * 3 + 2];
            int slot = slot(x, y, z);
            long key = SectionPos.asLong(x, y, z);
            if (slotSection[slot] == key) {
                ready += slotPasses[slot] == 0 ? 1 : 0;
                continue;
            }
            if (first >= FIRST_PER_FRAME || !Lattice.holds(x, y, z)) {
                continue;
            }
            if (saved == null) {
                saved = bind();
            }
            pass(x, y, z, true);
            slotSection[slot] = key;
            slotPasses[slot] = PASSES;
            first++;
        }
        if (first > 0) {
            GL42C.glMemoryBarrier(GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
        }
        int passes = 0;
        int start = cursor;
        for (int k = 0; k < count && passes < PASSES_PER_FRAME; k++) {
            int i = (start + k) % count;
            int x = cameraX + offsets[i * 3];
            int y = cameraY + offsets[i * 3 + 1];
            int z = cameraZ + offsets[i * 3 + 2];
            int slot = slot(x, y, z);
            if (slotPasses[slot] == 0 || slotSection[slot] != SectionPos.asLong(x, y, z)) {
                continue;
            }
            if (saved == null) {
                saved = bind();
            }
            pass(x, y, z, false);
            slotPasses[slot]--;
            passes++;
            cursor = (i + 1) % count;
        }
        if (saved != null) {
            GL42C.glMemoryBarrier(GL42C.GL_TEXTURE_FETCH_BARRIER_BIT | GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            endTimer();
            restore(saved);
        }
        dispatched = first + passes;
        return true;
    }

    private static void pass(int x, int y, int z, boolean first) {
        GL20C.glUniform3i(uSectionMin, x * 16, y * 16, z * 16);
        GL20C.glUniform1i(uFirst, first ? 1 : 0);
        GL43C.glDispatchCompute(2, 2, 2);
    }

    /** Binds the program, the lattice and the field; returns what was bound before (as LatticeField does). */
    private static int[] bind() {
        int[] saved = new int[4 + 6];
        saved[0] = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
        saved[1] = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        for (int unit = 0; unit < 2; unit++) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
            saved[2 + unit] = GL11C.glGetInteger(GL12C.GL_TEXTURE_BINDING_3D);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, unit == 0 ? Lattice.cellsTexture() : Lattice.airTexture());
        }
        saved[4] = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_NAME, 0);
        saved[5] = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_LEVEL, 0);
        saved[6] = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_LAYERED, 0);
        saved[7] = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_LAYER, 0);
        saved[8] = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_ACCESS, 0);
        saved[9] = GL30C.glGetIntegeri(GL42C.GL_IMAGE_BINDING_FORMAT, 0);
        GL42C.glBindImageTexture(0, texture, 0, true, 0, GL15C.GL_READ_WRITE, GL11C.GL_RGBA8);
        GL20C.glUseProgram(program);
        GL20C.glUniform3i(uLatticeMin, Lattice.windowMinX(), Lattice.windowMinY(), Lattice.windowMinZ());
        GL20C.glUniform3i(uLatticeSize, Lattice.width(), Lattice.HEIGHT, Lattice.width());
        GL20C.glUniform1i(uLog2Width, Integer.numberOfTrailingZeros(Lattice.width()));
        GL20C.glUniform3i(uNearMin, minX, minY, minZ);
        GL20C.glUniform3i(uNearSize, width, HEIGHT, width);
        if (!pending[nextQuery]) {
            GL33C.glQueryCounter(queries[nextQuery * 2], GL33C.GL_TIMESTAMP);
        }
        return saved;
    }

    private static void restore(int[] saved) {
        for (int unit = 0; unit < 2; unit++) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, saved[2 + unit]);
        }
        if (saved[4] != 0) {
            GL42C.glBindImageTexture(0, saved[4], saved[5], saved[6] != 0, saved[7], saved[8], saved[9]);
        } else {
            GL42C.glBindImageTexture(0, 0, 0, false, 0, GL15C.GL_READ_ONLY, GL11C.GL_RGBA8);
        }
        GL13C.glActiveTexture(saved[1]);
        GL20C.glUseProgram(saved[0]);
    }

    private static void endTimer() {
        if (!pending[nextQuery]) {
            GL33C.glQueryCounter(queries[nextQuery * 2 + 1], GL33C.GL_TIMESTAMP);
            pending[nextQuery] = true;
            nextQuery = (nextQuery + 1) % pending.length;
        }
    }

    private static void readTimer() {
        for (int i = 0; i < pending.length; i++) {
            if (pending[i] && GL15C.glGetQueryObjecti(queries[i * 2 + 1], GL15C.GL_QUERY_RESULT_AVAILABLE) != 0) {
                gpuMillis = (GL33C.glGetQueryObjectui64(queries[i * 2 + 1], GL15C.GL_QUERY_RESULT)
                        - GL33C.glGetQueryObjectui64(queries[i * 2], GL15C.GL_QUERY_RESULT)) / 1.0e6;
                gpuMillisMost = Math.max(gpuMillisMost, gpuMillis);
                pending[i] = false;
            }
        }
    }

    static String status() {
        if (checked && !available) {
            return "near field off (" + problem + ")";
        }
        return width == 0 ? "near field not started" : String.format(Locale.ROOT, "near field %d x %d x %d, %d of %d sections settled, %d passes last frame (last %.2f ms GPU, most %.2f)",
                width, HEIGHT, width, ready, offsets.length / 3, dispatched, gpuMillis, gpuMillisMost);
    }

    /** Dev checks: the texel of a block, {sky, lamp, air, open} in 0 to 255, read back from the GPU; null without a field. */
    static int[] texelForChecks(int x, int y, int z) {
        if (width == 0 || !Gl.hasClearTexImage()) {
            return null;
        }
        ByteBuffer out = MemoryUtil.memAlloc(width * HEIGHT * width * 4);
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, texture);
            GL11C.glGetTexImage(GL12C.GL_TEXTURE_3D, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, out);
            int i = (((z & (width - 1)) * HEIGHT + (y & (HEIGHT - 1))) * width + (x & (width - 1))) * 4;
            return new int[]{out.get(i) & 255, out.get(i + 1) & 255, out.get(i + 2) & 255, out.get(i + 3) & 255};
        } finally {
            MemoryUtil.memFree(out);
        }
    }
}
