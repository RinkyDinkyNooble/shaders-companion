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
 * Outside air is judged by the way it takes ({@link #passage}): a cave's mouth lets all of it in, a door or a gap in a
 * window frame only a part.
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
    private static final String[] STAGES = {"STAGE_PASSAGE", "STAGE_SPREAD"};
    private static final int PASSAGE = 0;
    private static final int SPREAD = 1;
    private static final int UNITS = 3;
    private static final int[] programs = new int[STAGES.length];
    private static final int[] uSectionMin = new int[STAGES.length];
    private static int uFirst;

    private static int texture;
    /** How wide the way through each block is and how far its lower faces are open (fog_near.csh, STAGE_PASSAGE; R32UI). */
    private static int passage;
    private static int width;
    private static int sections;
    private static int minX;
    private static int minY;
    private static int minZ;
    private static final int SECTIONS_Y = HEIGHT / 16;
    private static long[] slotSection = new long[0];
    private static int[] slotPasses = new int[0];
    /** Per section: its passages are to be worked out again before its next pass. */
    private static boolean[] slotStale = new boolean[0];
    private static int[] offsets = new int[0];
    private static int cursor;
    /** The sections new in this frame (x, y, z each). */
    private static final int[] newSlots = new int[FIRST_PER_FRAME * 3];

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

    static int passageTexture() {
        return passage;
    }

    /** The window's width in blocks while the field is kept, else 0. */
    static int width() {
        return width;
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
            for (int i = 0; i < STAGES.length; i++) {
                programs[i] = Shaders.link("fog_near " + STAGES[i], Shaders.compile(GL43C.GL_COMPUTE_SHADER, "fog_near.csh",
                        "#define " + STAGES[i] + "\n" + Shaders.source("lattice_air.glsl")));
                uSectionMin[i] = GL20C.glGetUniformLocation(programs[i], "u_SectionMin");
            }
        } catch (RuntimeException e) {
            ShadersCompanion.LOGGER.error("Shaders Companion: the fog's near field is off", e);
            problem = "its shader failed (see the log)";
            return false;
        }
        uFirst = GL20C.glGetUniformLocation(programs[SPREAD], "u_First");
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
            slotStale = new boolean[0];
            Gl.deleteTexture(texture);
            Gl.deleteTexture(passage);
            passage = 0;
            register();
        }
    }

    /**
     * The lattice uploaded a section whose blocks or light changed: it and what lies around it settle again. A passage is
     * made from the blocks up to 2 away along one axis, so only those of the section and its six face neighbours change.
     */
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
                        slotStale[slot] |= Math.abs(dx) + Math.abs(dy) + Math.abs(dz) <= 1;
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
        slotStale = new boolean[slotSection.length];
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
            Gl.deleteTexture(passage);
            passage = GL11C.glGenTextures();
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, passage);
            GL42C.glTexStorage3D(GL12C.GL_TEXTURE_3D, 1, GL30C.GL_R32UI, width, HEIGHT, width);
            GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
            GL11C.glTexParameteri(GL12C.GL_TEXTURE_3D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        }
        ByteBuffer open = MemoryUtil.memAlloc(4);
        try {
            open.put((byte) -1).put((byte) 0).put((byte) -1).put((byte) -1).flip();
            GL44C.glClearTexImage(texture, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, open);
            GL44C.glClearTexImage(passage, 0, GL30C.GL_RED_INTEGER, GL11C.GL_UNSIGNED_INT, (ByteBuffer) null);
        } finally {
            MemoryUtil.memFree(open);
        }
    }

    /**
     * Each frame after the lattice's update (render thread), with the camera's section: first passes for sections new in
     * the window, nearest first, then passes for those still settling, in turn.
     */
    static void update(int cameraX, int cameraY, int cameraZ) {
        dispatched = 0;
        if (!Lattice.kept() || !available()) {
            return;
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
        int count = offsets.length / 3;
        ready = 0;
        // Sections new in the window, and the passages of those and of the changed ones, before any pass reads them
        int first = 0;
        int passages = 0;
        for (int i = 0; i < count; i++) {
            int x = cameraX + offsets[i * 3];
            int y = cameraY + offsets[i * 3 + 1];
            int z = cameraZ + offsets[i * 3 + 2];
            int slot = slot(x, y, z);
            long key = SectionPos.asLong(x, y, z);
            boolean known = slotSection[slot] == key;
            if (known) {
                ready += slotPasses[slot] == 0 ? 1 : 0;
                if (!slotStale[slot]) {
                    continue;
                }
            }
            if (passages >= FIRST_PER_FRAME || !known && !Lattice.holds(x, y, z)) {
                continue;
            }
            if (saved == null) {
                saved = bind();
            }
            dispatch(PASSAGE, x, y, z);
            slotStale[slot] = false;
            passages++;
            if (!known) {
                slotSection[slot] = key;
                slotPasses[slot] = PASSES;
                newSlots[first * 3] = x;
                newSlots[first * 3 + 1] = y;
                newSlots[first * 3 + 2] = z;
                first++;
            }
        }
        if (passages > 0) {
            GL42C.glMemoryBarrier(GL42C.GL_TEXTURE_FETCH_BARRIER_BIT);
        }
        if (first > 0) {
            stage(SPREAD);
            GL20C.glUniform1i(uFirst, 1);
            for (int i = 0; i < first; i++) {
                dispatch(SPREAD, newSlots[i * 3], newSlots[i * 3 + 1], newSlots[i * 3 + 2]);
                if (Lattice.width() > width) {
                    // (The lattice had it already, so nothing tells the sections beside it)
                    settleBeside(newSlots[i * 3], newSlots[i * 3 + 1], newSlots[i * 3 + 2]);
                }
            }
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
            if (slotPasses[slot] == 0 || slotStale[slot] || slotSection[slot] != SectionPos.asLong(x, y, z)) {
                continue;
            }
            if (saved == null) {
                saved = bind();
            }
            if (passes == 0) {
                stage(SPREAD);
                GL20C.glUniform1i(uFirst, 0);
            }
            dispatch(SPREAD, x, y, z);
            slotPasses[slot]--;
            passes++;
            cursor = (i + 1) % count;
        }
        if (saved != null) {
            GL42C.glMemoryBarrier(GL42C.GL_TEXTURE_FETCH_BARRIER_BIT | GL42C.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            endTimer();
            restore(saved);
        }
        dispatched = passages + first + passes;
    }

    private static void settleBeside(int x, int y, int z) {
        for (int axis = 0; axis < 3; axis++) {
            for (int way = -1; way <= 1; way += 2) {
                int nx = x + (axis == 0 ? way : 0);
                int ny = y + (axis == 1 ? way : 0);
                int nz = z + (axis == 2 ? way : 0);
                int slot = slot(nx, ny, nz);
                if (slotSection[slot] == SectionPos.asLong(nx, ny, nz)) {
                    slotPasses[slot] = PASSES;
                }
            }
        }
    }

    private static void dispatch(int stage, int x, int y, int z) {
        GL20C.glUniform3i(uSectionMin[stage], x * 16, y * 16, z * 16);
        GL43C.glDispatchCompute(2, 2, 2);
    }

    /** Uses a stage's program with what it reads and writes. */
    private static void stage(int stage) {
        int program = programs[stage];
        GL20C.glUseProgram(program);
        windows(program);
        GL13C.glActiveTexture(GL13C.GL_TEXTURE2);
        GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, stage == PASSAGE ? Lattice.shapeTexture() : passage);
        if (stage == PASSAGE) {
            GL42C.glBindImageTexture(0, passage, 0, true, 0, GL15C.GL_WRITE_ONLY, GL30C.GL_R32UI);
        } else {
            GL42C.glBindImageTexture(0, texture, 0, true, 0, GL15C.GL_READ_WRITE, GL11C.GL_RGBA8);
        }
    }

    /** The uniforms of lattice_air.glsl, for the program in use: where the lattice and the near field are. */
    static void windows(int program) {
        GL20C.glUniform3i(GL20C.glGetUniformLocation(program, "u_LatticeMin"), Lattice.windowMinX(), Lattice.windowMinY(), Lattice.windowMinZ());
        GL20C.glUniform3i(GL20C.glGetUniformLocation(program, "u_LatticeSize"), Lattice.width(), Lattice.HEIGHT, Lattice.width());
        GL20C.glUniform1i(GL20C.glGetUniformLocation(program, "u_Log2Width"), Integer.numberOfTrailingZeros(Lattice.width()));
        GL20C.glUniform3i(GL20C.glGetUniformLocation(program, "u_NearMin"), minX, minY, minZ);
        GL20C.glUniform3i(GL20C.glGetUniformLocation(program, "u_NearSize"), width, HEIGHT, width);
    }

    /** Binds the lattice and the first stage; returns what was bound before (as LatticeField does). */
    private static int[] bind() {
        int[] saved = new int[2 + UNITS + 6];
        saved[0] = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
        saved[1] = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE);
        for (int unit = 0; unit < UNITS; unit++) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
            saved[2 + unit] = GL11C.glGetInteger(GL12C.GL_TEXTURE_BINDING_3D);
            if (unit < 2) {
                GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, unit == 0 ? Lattice.cellsTexture() : Lattice.airTexture());
            }
        }
        int i = 2 + UNITS;
        for (int name : new int[]{GL42C.GL_IMAGE_BINDING_NAME, GL42C.GL_IMAGE_BINDING_LEVEL, GL42C.GL_IMAGE_BINDING_LAYERED, GL42C.GL_IMAGE_BINDING_LAYER,
                GL42C.GL_IMAGE_BINDING_ACCESS, GL42C.GL_IMAGE_BINDING_FORMAT}) {
            saved[i++] = GL30C.glGetIntegeri(name, 0);
        }
        stage(PASSAGE);
        if (!pending[nextQuery]) {
            GL33C.glQueryCounter(queries[nextQuery * 2], GL33C.GL_TIMESTAMP);
        }
        return saved;
    }

    private static void restore(int[] saved) {
        for (int unit = 0; unit < UNITS; unit++) {
            GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, saved[2 + unit]);
        }
        int i = 2 + UNITS;
        if (saved[i] != 0) {
            GL42C.glBindImageTexture(0, saved[i], saved[i + 1], saved[i + 2] != 0, saved[i + 3], saved[i + 4], saved[i + 5]);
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
