package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.Config;
import com.rinkynooble.shaderscompanion.client.Feature;
import com.rinkynooble.shaderscompanion.client.Gl;
import com.rinkynooble.shaderscompanion.client.GpuMemory;
import com.rinkynooble.shaderscompanion.client.StagingRing;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrays;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL43C;

/**
 * The far terrain's GPU buffers (render thread only), owned by {@link FarRenderer}:
 * <ul>
 * <li><b>Geometry</b>: one buffer of uints holding every uploaded mesh as its quads (2 uints a quad, as
 * {@link NodeMesh#quads}) followed by its palette (1 uint an entry), each mesh in one run of it ({@link GeometryRuns}).
 * It starts at {@link #FIRST_GEOMETRY_BYTES} and doubles (a copy on the GPU) when a mesh doesn't fit, up to
 * {@code farGpuMb} (at most the GPU's largest shader storage block, and no further than the graphics card had memory
 * for). The residency sends no more than fits ({@link MeshRoom}); a mesh that finds no run all the same, between many
 * small ones, waits until others have gone.</li>
 * <li><b>Node records</b>: {@link #RECORD_INTS} ints per record slot (layout at {@link #record}); a slot whose level
 * is -1 is free. Slots are reused; the selection pass walks slots 0 to {@link #recordHigh}.</li>
 * <li><b>Colour tables</b> ({@link StateColors}): its colours, info and biome colours as three buffers.</li>
 * <li>The <b>vertex array</b> ({@link #bind}): one int per record slot (its index) as the per-instance attribute, so a
 * draw command's base instance names its record, and the index pattern all quads share (quad q: 4q, 4q + 1, 4q + 2, 4q,
 * 4q + 2, 4q + 3), which a command offsets to its range by its base vertex (4 per quad), so the vertex cache shades each
 * corner once.</li>
 * </ul>
 * Meshes are uploaded in the order they arrive ({@link #markDirty}), within a byte and time budget a frame and only as
 * much as the GPU has read of the frames before ({@link StagingRing}), so no write waits for it; once a mesh is on the
 * GPU the render thread keeps only its {@link NodeMesh#stub}.
 */
final class FarGpuBuffers {
    static final int RECORD_INTS = 53;
    private static final int RECORD_BYTES = RECORD_INTS * 4;
    private static final long FIRST_GEOMETRY_BYTES = 32L << 20;
    private static final int FIRST_RECORDS = 4096;
    /** Most bytes uploaded a frame, and most render-thread time spent on uploads (whichever comes first). */
    private static final long UPLOAD_BYTES_PER_FRAME = 4L << 20;
    private static final long UPLOAD_NANOS_PER_FRAME = 1_500_000L;
    /** The quads one draw command can have (the index pattern's length); a node's range holds 16,384 at most. */
    private static final int PATTERN_QUADS = 65536;
    /** The staging ring, in ints: two such frames, and more than ten times the largest mesh. */
    private static final int STAGING_INTS = (int) (2 * UPLOAD_BYTES_PER_FRAME / 4);

    /** One uploaded mesh: its record slot and its geometry run. */
    private record Slot(int record, int unit, int units, int quads) {
    }

    int geometry;
    long geometryBytes;
    int records;
    int recordCapacity;
    private int instanceIds;
    private int vertexArray;
    private int quadPattern;
    /** The vertex array reads another buffer of instance ids, or isn't made yet. */
    private boolean vertexArrayStale;
    int colours;
    int info;
    int biomes;
    /** Record slots below this may be in use (the selection's invocation count). */
    int recordHigh;
    /** Grows each time every mesh goes ({@link #clearAll}): what was drawn from the old ones is stale. */
    int generation;
    private StagingRing staging;
    private long coloursVersion = -1;
    private int[] coloursUploaded;
    private int[] biomesUploaded;
    /** States and biomes whose colours are uploaded (the shaders draw others grey). */
    int stateCount;
    int biomeCount;

    private final GeometryRuns runs = new GeometryRuns();
    private final Long2ObjectOpenHashMap<Slot> slots = new Long2ObjectOpenHashMap<>();
    private final IntArrayList freeRecords = new IntArrayList();
    /** Nodes whose mesh on the GPU differs from the render thread's, in arrival order. */
    private final LongLinkedOpenHashSet dirty = new LongLinkedOpenHashSet();
    private final int[] record = new int[RECORD_INTS];
    /** A free record's level. */
    private static final int[] NO_LEVEL = {-1};
    /** Nodes whose mesh found no run long enough: tried again, the nearest first, once others gave theirs back. */
    private final LongOpenHashSet waitingForRoom = new LongOpenHashSet();
    private boolean roomFreed;
    /** The GPU's largest shader storage block in bytes (0: not asked yet; render thread). */
    private static long storageBlockLimit;
    /** The geometry buffer's size when the graphics card had no memory for a larger one; it stays there until the buffers are made again. */
    private long cardLimit = Long.MAX_VALUE;
    /** The player was told that the card is full (once a game). */
    private static boolean cardFullTold;

    // Statistics
    long quadsOnGpu;
    long uploads;
    /** Bytes uploaded in each of the last seconds (for the status line's rate). */
    private long secondStart;
    private long secondBytes;
    long lastSecondBytes;

    FarGpuBuffers() {
        try {
            geometryBytes = Math.min(FIRST_GEOMETRY_BYTES, mostGeometryBytes());
            geometry = newBuffer(geometryBytes);
            runs.grow((int) (geometryBytes / GeometryRuns.UNIT_BYTES));
            recordCapacity = FIRST_RECORDS;
            records = newBuffer((long) recordCapacity * RECORD_BYTES);
            clearRecords(0, recordCapacity);
            instanceIds = newInstanceIds(recordCapacity);
            colours = newBuffer(16);
            info = newBuffer(16);
            biomes = newBuffer(16);
            staging = new StagingRing(STAGING_INTS);
        } catch (RuntimeException e) {
            delete();
            throw e;
        }
    }

    /** farGpuMb in bytes, within the GPU's largest shader storage block (logged once when that limits it) and what the card has room for. */
    long mostGeometryBytes() {
        long wanted = (long) Config.FAR_GPU_MB.get() << 20;
        if (storageBlockLimit == 0) {
            long limit = GL32C.glGetInteger64(GL43C.GL_MAX_SHADER_STORAGE_BLOCK_SIZE);
            storageBlockLimit = limit > 0 ? limit / GeometryRuns.UNIT_BYTES * GeometryRuns.UNIT_BYTES : Long.MAX_VALUE;
            if (wanted > storageBlockLimit) {
                ShadersCompanion.LOGGER.info("Shaders Companion far terrain: farGpuMb ({} MB) is past this GPU's largest storage buffer; the geometry stays within {} MB",
                        wanted >> 20, storageBlockLimit >> 20);
            }
        }
        return Math.min(Math.min(wanted, storageBlockLimit), cardLimit);
    }

    /** A buffer of this size with undefined contents (bound and unbound on GL_COPY_WRITE_BUFFER: the caller saves it). */
    private static int newBuffer(long bytes) {
        return GpuMemory.buffer("the distant land", bytes, GL15C.GL_DYNAMIC_DRAW);
    }

    private static int newInstanceIds(int count) {
        int[] ids = new int[count];
        for (int i = 0; i < count; i++) {
            ids[i] = i;
        }
        int id = GL15C.glGenBuffers();
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, id);
        GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, ids, GL15C.GL_STATIC_DRAW);
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
        return id;
    }

    /** Marks these record slots as free: every int -1, the level among them. */
    private void clearRecords(int from, int to) {
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, records);
        GL43C.glClearBufferSubData(GL31C.GL_COPY_WRITE_BUFFER, GL30C.GL_R32I, (long) from * RECORD_BYTES, (long) (to - from) * RECORD_BYTES, GL30C.GL_RED_INTEGER,
                GL11C.GL_INT, new int[]{-1});
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
    }

    /** Deletes every buffer (the GPU path went off: the far terrain is drawn neither on screen nor into the views). */
    void delete() {
        for (int id : new int[]{geometry, records, instanceIds, quadPattern, colours, info, biomes}) {
            if (id != 0) {
                GL15C.glDeleteBuffers(id);
            }
        }
        geometry = records = instanceIds = quadPattern = colours = info = biomes = 0;
        if (vertexArray != 0) {
            GL30C.glDeleteVertexArrays(vertexArray);
            vertexArray = 0;
        }
        if (staging != null) {
            staging.delete();
            staging = null;
        }
        slots.clear();
        dirty.clear();
        waitingForRoom.clear();
    }

    /** Every mesh gone (a new residency, or the store stopped): every slot freed. */
    void clearAll() {
        generation++;
        int saved = GL11C.glGetInteger(GL31C.GL_COPY_WRITE_BUFFER);
        clearRecords(0, recordCapacity);
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, saved);
        slots.clear();
        dirty.clear();
        runs.clear();
        freeRecords.clear();
        recordHigh = 0;
        quadsOnGpu = 0;
        waitingForRoom.clear();
    }

    void markDirty(long key) {
        dirty.add(key);
    }

    int dirtyCount() {
        return dirty.size();
    }

    int meshesOnGpu() {
        return slots.size();
    }

    long geometryBytesUsed() {
        return runs.used() * GeometryRuns.UNIT_BYTES;
    }

    /** Meshes that wait for a run long enough (not drawn). */
    int waiting() {
        return waitingForRoom.size();
    }

    /** Video memory of every buffer here, in bytes. */
    long bytesAllocated() {
        return geometryBytes + (long) recordCapacity * (RECORD_BYTES + 4) + (quadPattern == 0 ? 0 : PATTERN_QUADS * 24L) + (coloursUploaded == null ? 0 : coloursUploaded.length / 6 * 7 * 4L)
                + (biomesUploaded == null ? 0 : biomesUploaded.length * 4L) + staging.bytes();
    }

    /** Binds what the far terrain's programs draw from: the vertex array and the storage buffers (the caller saves the bindings). */
    void bind() {
        if (vertexArray == 0) {
            vertexArray = GL30C.glGenVertexArrays();
            int[] pattern = new int[PATTERN_QUADS * 6];
            int[] corners = {0, 1, 2, 0, 2, 3};
            for (int i = 0; i < pattern.length; i++) {
                pattern[i] = i / 6 * 4 + corners[i % 6];
            }
            quadPattern = GL15C.glGenBuffers();
            Gl.bindVertexArray(vertexArray);
            GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, quadPattern);
            GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, pattern, GL15C.GL_STATIC_DRAW);
            vertexArrayStale = true;
        }
        Gl.bindVertexArray(vertexArray);
        if (vertexArrayStale) {
            vertexArrayStale = false;
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, instanceIds);
            GL20C.glEnableVertexAttribArray(0);
            GL30C.glVertexAttribIPointer(0, 1, GL11C.GL_INT, 4, 0L);
            Gl.vertexAttribDivisor(0, 1);
        }
        int[] storage = {geometry, records, 0, 0, colours, info, biomes};
        for (int binding = 0; binding < storage.length; binding++) {
            if (storage[binding] != 0) {
                GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, binding, storage[binding]);
            }
        }
    }

    /**
     * The frame's uploads: the colour tables' changes, then the GPU in step with the render thread's meshes for the dirty
     * nodes, oldest first, within the frame's byte and time budget: a node with a full mesh is uploaded (replacing its old
     * one) and its entry in {@code meshes} becomes a stub; a node no longer in {@code meshes} is freed.
     * GL_COPY_WRITE_BUFFER and GL_COPY_READ_BUFFER are put back.
     */
    void upload(Long2ObjectOpenHashMap<NodeMesh> meshes, FarCamera camera) {
        int savedWrite = GL11C.glGetInteger(GL31C.GL_COPY_WRITE_BUFFER);
        int savedRead = GL11C.glGetInteger(GL31C.GL_COPY_READ_BUFFER);
        try {
            uploadColours();
            uploadMeshes(meshes, camera);
            staging.endFrame();
        } finally {
            GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, savedWrite != 0 && GL15C.glIsBuffer(savedWrite) ? savedWrite : 0);
            GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, savedRead != 0 && GL15C.glIsBuffer(savedRead) ? savedRead : 0);
        }
    }

    private void uploadMeshes(Long2ObjectOpenHashMap<NodeMesh> meshes, FarCamera camera) {
        long now = System.nanoTime();
        if (now - secondStart >= 1_000_000_000L) {
            lastSecondBytes = secondBytes;
            secondBytes = 0;
            secondStart = now;
        }
        if (roomFreed) {
            roomFreed = false;
            retryWaiting(camera);
        }
        long bytes = 0;
        int meshesUploaded = 0;
        int recordsBefore = recordCapacity;
        long geometryBefore = geometryBytes;
        while (!dirty.isEmpty() && bytes < UPLOAD_BYTES_PER_FRAME && System.nanoTime() - now < UPLOAD_NANOS_PER_FRAME) {
            long key = dirty.firstLong();
            NodeMesh mesh = meshes.get(key);
            boolean gone = mesh == null || mesh.empty();
            boolean whole = !gone && !mesh.stubbed();
            if ((gone || whole) && !staging.reserve(RECORD_INTS + (whole ? mesh.quads.length + mesh.palette.length : 0))) {
                // The GPU hasn't read the last frames' uploads yet
                break;
            }
            dirty.removeFirstLong();
            waitingForRoom.remove(key);
            if (gone) {
                release(key);
            } else if (whole && put(mesh)) {
                bytes += mesh.bytes() + RECORD_BYTES;
                meshesUploaded++;
                meshes.put(key, mesh.stub());
            }
        }
        secondBytes += bytes;
        long nanos = System.nanoTime() - now;
        if (nanos > 4_000_000L) {
            ShadersCompanion.LOGGER.debug("Shaders Companion far terrain: a slow upload frame, {} us for {} meshes ({} KB){}{}", nanos / 1000, meshesUploaded, bytes >> 10,
                    recordCapacity != recordsBefore ? ", records grown to " + recordCapacity : "", geometryBytes != geometryBefore ? ", geometry grown" : "");
        }
    }

    /** Uploads a mesh into a new run and its record (their staging room is reserved); false when it doesn't fit. */
    private boolean put(NodeMesh mesh) {
        int units = mesh.units();
        int unit = runs.take(units);
        if (unit < 0 && grow()) {
            unit = runs.take(units);
        }
        Slot old = slots.get(mesh.key);
        if (unit < 0 && old != null) {
            // No room beside the old copy: in its place, if that is long enough with what is free around it
            giveBack(old);
            old = new Slot(old.record, 0, 0, 0);
            slots.put(mesh.key, old);
            unit = runs.take(units);
        }
        int slot = unit < 0 ? -1 : old != null ? old.record : newRecord();
        if (slot < 0) {
            if (unit >= 0) {
                runs.giveBack(unit, units);
            }
            // Not drawn; its old mesh (if any) goes, so nothing stale stays on screen
            release(mesh.key);
            waitingForRoom.add(mesh.key);
            return false;
        }
        staging.put(mesh.quads, 0, mesh.quads.length);
        staging.put(mesh.palette, 0, mesh.palette.length);
        staging.copyTo(geometry, unit * GeometryRuns.UNIT_BYTES);
        writeRecord(slot, mesh, unit * (GeometryRuns.UNIT_UINTS / 2), unit * GeometryRuns.UNIT_UINTS + mesh.quads.length);
        if (old != null) {
            giveBack(old);
        }
        slots.put(mesh.key, new Slot(slot, unit, units, mesh.quadCount));
        quadsOnGpu += mesh.quadCount;
        uploads++;
        return true;
    }

    private void giveBack(Slot slot) {
        if (slot.units > 0) {
            runs.giveBack(slot.unit, slot.units);
            quadsOnGpu -= slot.quads;
            roomFreed = true;
        }
    }

    /**
     * A record (ints): 0-2 the node's origin in blocks, 3 its level (-1: a free slot), 4 its first quad in the
     * geometry buffer (in quads), 5 its palette's first uint, 6 and 7 its geometry box in voxels (min, max: x | y << 6
     * | z << 12), 8-19 each range's first quad (absolute, in quads), 20-31 each range's quad count, 32-43 each range's
     * opaque quads (from its start), 44 the caves' first quad (absolute, in quads), 45 their walls' quads, 46 the opaque
     * ones of them, 47-52 the caves' ends' quads by direction, one after the other behind the walls ({@link NodeMesh#caves}).
     */
    private void writeRecord(int slot, NodeMesh mesh, int quadBase, int paletteBase) {
        int[] r = record;
        int blocks = Node.SIZE << mesh.level;
        r[0] = mesh.x * blocks;
        r[1] = mesh.y * blocks;
        r[2] = mesh.z * blocks;
        r[3] = mesh.level;
        r[4] = quadBase;
        r[5] = paletteBase;
        r[6] = mesh.box[0] | mesh.box[1] << 6 | mesh.box[2] << 12;
        r[7] = mesh.box[3] | mesh.box[4] << 6 | mesh.box[5] << 12;
        for (int i = 0; i < NodeMesh.RANGES; i++) {
            r[8 + i] = quadBase + mesh.rangeStart[i];
            r[20 + i] = mesh.rangeCount[i];
            r[32 + i] = mesh.rangeOpaque[i];
        }
        System.arraycopy(mesh.caves, 0, r, 44, NodeMesh.CAVES);
        r[44] += quadBase;
        staging.put(r, 0, RECORD_INTS);
        staging.copyTo(records, (long) slot * RECORD_BYTES);
    }

    /** Runs were given back: the waiting meshes are marked for upload again, the nearest first. */
    private void retryWaiting(FarCamera camera) {
        long[] keys = waitingForRoom.toLongArray();
        LongArrays.quickSort(keys, (a, b) -> Double.compare(distance(camera, a), distance(camera, b)));
        for (long key : keys) {
            dirty.add(key);
        }
        waitingForRoom.clear();
    }

    private static double distance(FarCamera camera, long key) {
        return FarRings.distance(camera, Node.keyLevel(key), Node.keyX(key), Node.keyY(key), Node.keyZ(key));
    }

    /** Frees a node's slot and run (its mesh went, or became empty; the staging room for its record is reserved). */
    private void release(long key) {
        Slot s = slots.remove(key);
        if (s == null) {
            return;
        }
        giveBack(s);
        staging.put(NO_LEVEL, 0, 1);
        staging.copyTo(records, (long) s.record * RECORD_BYTES + 12);
        freeRecords.add(s.record);
    }

    private int newRecord() {
        if (!freeRecords.isEmpty()) {
            return freeRecords.removeInt(freeRecords.size() - 1);
        }
        if (recordHigh >= recordCapacity) {
            int capacity = recordCapacity * 2;
            // Not asked again once the card was full: every waiting mesh would try, every frame
            int bigger = cardLimit != Long.MAX_VALUE ? 0 : GpuMemory.tryBuffer((long) capacity * RECORD_BYTES, GL15C.GL_DYNAMIC_DRAW);
            if (bigger == 0) {
                cardFull();
                return -1;
            }
            copy(records, bigger, (long) recordCapacity * RECORD_BYTES);
            GL15C.glDeleteBuffers(records);
            records = bigger;
            int oldCapacity = recordCapacity;
            recordCapacity = capacity;
            clearRecords(oldCapacity, capacity);
            GL15C.glDeleteBuffers(instanceIds);
            instanceIds = newInstanceIds(capacity);
            vertexArrayStale = true;
        }
        return recordHigh++;
    }

    /** Doubles the geometry buffer (copied on the GPU), up to farGpuMb; false when it is there already, or the card has no room. */
    private boolean grow() {
        long max = mostGeometryBytes();
        if (geometryBytes >= max) {
            return false;
        }
        long bigger = Math.min(max, geometryBytes * 2);
        long start = System.nanoTime();
        int buffer = GpuMemory.tryBuffer(bigger, GL15C.GL_DYNAMIC_DRAW);
        if (buffer == 0 || !GpuMemory.fits(() -> copy(geometry, buffer, geometryBytes))) {
            if (buffer != 0) {
                GL15C.glDeleteBuffers(buffer);
            }
            cardFull();
            return false;
        }
        GL15C.glDeleteBuffers(geometry);
        geometry = buffer;
        geometryBytes = bigger;
        runs.grow((int) (bigger / GeometryRuns.UNIT_BYTES));
        roomFreed = true;
        ShadersCompanion.LOGGER.info("Shaders Companion far terrain: geometry buffer grown to {} MB in {} us (the render thread's part of the copy)", bigger >> 20,
                (System.nanoTime() - start) / 1000);
        return true;
    }

    /** The graphics card has no memory left for more geometry: what is there stays, and the player is told once. */
    private void cardFull() {
        if (cardLimit != Long.MAX_VALUE) {
            return;
        }
        cardLimit = geometryBytes;
        ShadersCompanion.LOGGER.warn("Shaders Companion far terrain: the graphics card has no memory left for more than {} MB of geometry", geometryBytes >> 20);
        if (!cardFullTold) {
            cardFullTold = true;
            Feature.chat.accept("Shaders Companion: the graphics card has no memory left for all of Horizon Terrain, so the farthest land is left out."
                    + " A shorter farRange, a lower resolution or smaller shadow maps need less.");
        }
    }

    private static void copy(int from, int to, long bytes) {
        GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, from);
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, to);
        GL31C.glCopyBufferSubData(GL31C.GL_COPY_READ_BUFFER, GL31C.GL_COPY_WRITE_BUFFER, 0, 0, bytes);
        GL15C.glBindBuffer(GL31C.GL_COPY_READ_BUFFER, 0);
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, 0);
    }

    /** Uploads what changed in StateColors' tables: the whole of one that was replaced, else the states worked out since. */
    private void uploadColours() {
        if (StateColors.version() == coloursVersion) {
            return;
        }
        int[] c = StateColors.colours();
        int[] in = StateColors.info();
        int from = StateColors.changedFrom();
        int count = StateColors.changedTo() - from;
        if (c != coloursUploaded || count * 7 > STAGING_INTS / 2) {
            replace(colours, c);
            replace(info, in);
            coloursUploaded = c;
        } else if (count > 0) {
            if (!staging.reserve(count * 7)) {
                return;
            }
            staging.put(c, from * 6, count * 6);
            staging.copyTo(colours, from * 24L);
            staging.put(in, from, count);
            staging.copyTo(info, from * 4L);
        }
        int[] b = StateColors.biomeColours();
        if (b != biomesUploaded) {
            replace(biomes, b);
            biomesUploaded = b;
        }
        coloursVersion = StateColors.version();
        StateColors.uploaded();
        stateCount = StateColors.resolvedStates();
        biomeCount = b.length / 4;
    }

    /** New contents for a buffer, in new memory (the GPU may still read the old). */
    private static void replace(int buffer, int[] data) {
        GL15C.glBindBuffer(GL31C.GL_COPY_WRITE_BUFFER, buffer);
        if (data.length == 0) {
            GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, 16, GL15C.GL_DYNAMIC_DRAW);
        } else {
            GL15C.glBufferData(GL31C.GL_COPY_WRITE_BUFFER, data, GL15C.GL_DYNAMIC_DRAW);
        }
    }
}
