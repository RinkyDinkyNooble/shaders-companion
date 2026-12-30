package com.rinkynooble.shaderscompanion.client.view;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.nio.ByteBuffer;
import net.minecraft.util.Mth;
import org.lwjgl.system.MemoryUtil;

/**
 * The vertices of one layer of the collected entities, quad after quad in the layout cube_entity.vsh reads, in native memory
 * that grows with them: every entity's that draws with one render type. A layer without memory ({@link #nowhere}) drops
 * what it is given.
 */
final class EntityVertices {
    /**
     * Bytes per vertex: position float3, colour ubyte4, texture float2, light ushort2, normal byte4, id ushort, then a
     * ushort with {@link #GLOWS} on a glowing layer and the overlay's code from bit {@link #OVERLAY_SHIFT} on.
     */
    static final int STRIDE = 36;
    private static final int INTS_PER_VERTEX = STRIDE / 4;
    static final int GLOWS = 1;
    static final int OVERLAY_SHIFT = 8;
    /** The overlay's code for a hurt mob's red; 0 is none, 1 to 15 a whiter and whiter flash. */
    static final int RED_OVERLAY = 16;
    /** What cube_entity.vsh is told of this. */
    static final String DEFINES = "#define GLOWS " + GLOWS + "u\n#define OVERLAY_SHIFT " + OVERLAY_SHIFT + "u\n#define RED_OVERLAY " + RED_OVERLAY + "u\n";

    final DrawnType type;
    /** {@link EntityCapture#KIND_OPAQUE} and the others. */
    final int kind;
    /** Where the layer stands among the others, 0 before its first use ({@link LayerOrder}). */
    long place;
    /** The vertices come as triangles: each is kept as a quad whose last corner is there twice. */
    private final boolean triangles;
    private final boolean overlay;
    /** Fully lit, whatever light the vertices have. */
    private final boolean glowing;
    private ByteBuffer data;
    private int count;
    /** What vertices are for: the views and the lamps' shadows, the views alone, or the shadows alone. */
    static final int ALL = 0;
    static final int VIEWS = 1;
    static final int SHADOWS = 2;
    /** The runs of vertices that aren't for all, first to last: where each begins, where it ends, what it is for. */
    private final IntArrayList limited = new IntArrayList();

    EntityVertices(DrawnType type, int kind) {
        this(type, kind, MemoryUtil.memAlloc(STRIDE * 1024));
    }

    private EntityVertices(DrawnType type, int kind, ByteBuffer data) {
        this.type = type;
        this.kind = kind;
        this.triangles = type != null && type.triangles();
        this.overlay = type != null && type.overlay();
        this.glowing = kind == EntityCapture.KIND_EMISSIVE;
        this.data = data;
    }

    /** For render types the views leave out. */
    static EntityVertices nowhere() {
        return new EntityVertices(null, EntityCapture.KIND_OPAQUE, null);
    }

    boolean takesNothing() {
        return this.data == null;
    }

    /**
     * The code of a place in Minecraft's overlay texture, which every entity vertex names: the upper rows are a hurt mob's
     * red, the lower ones white, more of it from left to right (a creeper or TNT about to explode).
     */
    static int overlayCode(int u, int v) {
        return v < 8 ? RED_OVERLAY : Mth.clamp(u, 0, 15);
    }

    int count() {
        return this.count;
    }

    /** The memory held, in bytes. */
    long bytes() {
        return this.data == null ? 0L : this.data.capacity();
    }

    /** Drops every vertex: a new collection starts. */
    void empty() {
        this.count = 0;
        this.limited.clear();
    }

    /** The vertices from this one on are for the views alone ({@link #VIEWS}) or for the lamps' shadows alone ({@link #SHADOWS}). */
    void limitFrom(int first, int use) {
        if (this.count == first) {
            return;
        }
        int last = this.limited.size() - 1;
        if (last > 0 && this.limited.getInt(last - 1) == first && this.limited.getInt(last) == use) {
            this.limited.set(last - 1, this.count);
        } else {
            this.limited.add(first);
            this.limited.add(this.count);
            this.limited.add(use);
        }
    }

    /** Takes a run of vertices that are all for the same. */
    interface Runs {
        void run(int first, int count, int use);
    }

    /** All the vertices in their order, in as few runs as they come to. */
    void eachRun(Runs to) {
        int at = 0;
        for (int i = 0; i < this.limited.size(); i += 3) {
            int from = this.limited.getInt(i);
            int end = this.limited.getInt(i + 1);
            if (from > at) {
                to.run(at, from - at, ALL);
            }
            to.run(from, end - from, this.limited.getInt(i + 2));
            at = end;
        }
        if (this.count > at) {
            to.run(at, this.count - at, ALL);
        }
    }

    /** Drops the vertices from this one on. */
    void cutTo(int vertices) {
        this.count = vertices;
    }

    /** Drops a quad that was left unfinished: it would shift every quad after it. */
    void cutToQuads() {
        this.count -= this.count % 4;
    }

    void free() {
        MemoryUtil.memFree(this.data);
        this.data = null;
        this.count = 0;
    }

    /** Adds a vertex: its colour as RGBA bytes (red lowest), its {@link #overlayCode}, block and sky light as two shorts (block lower). */
    void add(float x, float y, float z, int color, float u, float v, int overlay, int light, float nx, float ny, float nz, int id) {
        if (this.data == null) {
            return;
        }
        this.reserve(1);
        long address = this.address(this.count);
        MemoryUtil.memPutFloat(address, x);
        MemoryUtil.memPutFloat(address + 4, y);
        MemoryUtil.memPutFloat(address + 8, z);
        MemoryUtil.memPutInt(address + 12, color);
        MemoryUtil.memPutFloat(address + 16, u);
        MemoryUtil.memPutFloat(address + 20, v);
        int shown = this.glowing ? (240 | 240 << 16) : light;
        MemoryUtil.memPutShort(address + 24, (short) (shown & 0xFFFF));
        MemoryUtil.memPutShort(address + 26, (short) (shown >>> 16));
        MemoryUtil.memPutByte(address + 28, normalByte(nx));
        MemoryUtil.memPutByte(address + 29, normalByte(ny));
        MemoryUtil.memPutByte(address + 30, normalByte(nz));
        MemoryUtil.memPutByte(address + 31, (byte) 0);
        MemoryUtil.memPutShort(address + 32, (short) id);
        MemoryUtil.memPutShort(address + 34, (short) ((this.glowing ? GLOWS : 0) | (this.overlay ? overlay << OVERLAY_SHIFT : 0)));
        this.count++;
        if (this.triangles && this.count % 4 == 3) {
            this.reserve(1);
            MemoryUtil.memCopy(this.address(this.count - 1), this.address(this.count), STRIDE);
            this.count++;
        }
    }

    private static byte normalByte(float value) {
        return (byte) Math.round(Mth.clamp(value, -1.0F, 1.0F) * 127.0F);
    }

    /** Copies every vertex to {@code target}, whose first vertex here is number {@code vertex}. */
    void writeTo(ByteBuffer target, int vertex) {
        MemoryUtil.memCopy(this.address(0), MemoryUtil.memAddress(target) + (long) vertex * STRIDE, (long) this.count * STRIDE);
    }

    /** Copies the vertices from {@code from} on into {@code out} from {@code at} on, as ints; returns where the next would go. */
    int copyFrom(int from, int[] out, int at) {
        int ints = (this.count - from) * INTS_PER_VERTEX;
        MemoryUtil.memIntBuffer(this.address(from), ints).get(out, at, ints);
        return at + ints;
    }

    /** The ints {@link #copyFrom} needs for this many vertices. */
    static int ints(int vertices) {
        return vertices * INTS_PER_VERTEX;
    }

    /** Appends vertices copied with {@link #copyFrom}, moved by dx, dy, dz; returns where the next ones start. */
    int append(int[] copied, int at, int vertices, float dx, float dy, float dz) {
        this.reserve(vertices);
        long address = this.address(this.count);
        MemoryUtil.memIntBuffer(address, ints(vertices)).put(copied, at, ints(vertices));
        // Then each vertex's position moved
        for (int v = 0; v < vertices; v++, address += STRIDE, at += INTS_PER_VERTEX) {
            MemoryUtil.memPutFloat(address, Float.intBitsToFloat(copied[at]) + dx);
            MemoryUtil.memPutFloat(address + 4, Float.intBitsToFloat(copied[at + 1]) + dy);
            MemoryUtil.memPutFloat(address + 8, Float.intBitsToFloat(copied[at + 2]) + dz);
        }
        this.count += vertices;
        return at;
    }

    private long address(int vertex) {
        return MemoryUtil.memAddress(this.data) + (long) vertex * STRIDE;
    }

    /** Makes room for this many more vertices. */
    private void reserve(int more) {
        long needed = (long) (this.count + more) * STRIDE;
        if (needed > this.data.capacity()) {
            int capacity = this.data.capacity();
            while (capacity < needed) {
                capacity *= 2;
            }
            this.data = MemoryUtil.memRealloc(this.data, capacity);
        }
    }
}
