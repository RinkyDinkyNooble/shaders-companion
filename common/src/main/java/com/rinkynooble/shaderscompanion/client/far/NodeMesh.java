package com.rinkynooble.shaderscompanion.client.far;

/**
 * One node's mesh, made by {@link NodeMesher} from a {@link MeshJob} and passed to
 * the render thread through {@link FarResidency}'s outbox. Immutable once made; any thread may read it.
 * <p>
 * <b>Quads</b>: {@link #quads} holds 2 ints a quad (8 bytes, little-endian ints when uploaded as they are), sorted into
 * 12 ranges, range {@code 2 * direction + (border ? 1 : 0)} with the direction as Minecraft's {@code Direction}
 * ordinal (0 down -y, 1 up +y, 2 north -z, 3 south +z, 4 west -x, 5 east +x). {@link #rangeStart} and
 * {@link #rangeCount} are in quads. Within a range the opaque quads come first ({@link #rangeOpaque} of them), then
 * the translucent ones (water, stained glass, ice: states drawn in the translucent pass), so the opaque pass and the
 * water and glass pass each draw one part of the same 12 ranges.
 * <ul>
 * <li>word 0: bits 0-4 x, 5-9 y, 10-14 z (the voxel in the node whose face this is: the quad's corner with the lowest
 * u and v), 15-19 width - 1 (along u), 20-24 height - 1 (along v), 25-27 the direction (also implied by the range),
 * 28 an inside face ({@link #INSIDE}), 29-31 zero.</li>
 * <li>word 1: bits 0-13 the index into {@link #palette}, 14-21 the light of the voxel in front of the face (sky light
 * in the high nibble, block light in the low one, as the store keeps it), 22-30 zero, 31 planted ({@link #PLANTED}: the
 * far terrain leaves the plant out, and {@code far_terrain.vsh} darkens the face as plants darken the chunk terrain's
 * ground).</li>
 * </ul>
 * Inside faces are only among the caves' (below).
 * <p>
 * The in-plane axes: down and up faces u = x, v = z; north and south u = x, v = y; west and east u = z, v = y. A face
 * lies on the voxel's side in its direction: an up face of voxel y at height y + 1, a down face at y, and so on, in
 * voxels of {@code 2^level} blocks from the node's origin ({@link #x} * 32 * 2^level blocks, likewise y and z).
 * <p>
 * <b>Border ranges</b> hold the faces on the node's side in that direction that the neighbour node at the same level
 * hides (its voxel there is solid, filled or unknown, or see-through in front of a see-through face; a water face only
 * where the neighbour's voxel is water too): the seam faces, to be drawn only where that neighbour is drawn at another
 * level or not at all, and only where the neighbour's voxel is within {@link NodeMesher#SEAM_REACH} voxels of an open
 * one in its face layer (near the surface, where a coarser or finer level can differ). Faces on that side that are seen at the same level are in the direction's main range.
 * <p>
 * <b>Caves</b> ({@link #caves}, for nodes around the chunk terrain's edge, {@link MeshJob#caves}): quads after the 12
 * ranges', for a view that comes along a cave out of the chunk terrain into filled dark air, where the ranges hold
 * nothing that faces it. First the walls, every direction together (opaque, then translucent): the faces of what the
 * cave runs through towards the dark air, and stone where the dark air meets unknown terrain. Then per direction the
 * cave's end on that side of the node, drawn only where the node beyond it doesn't draw its caves: stone on the inside
 * of the side's filled voxels.
 * <p>
 * <b>Palette</b>: per entry a store state id in bits 0-19 and a store biome id in bits 20-31 (biome 0 for states
 * without a biome's tint, so their faces merge across biomes). Water-like voxels (water, kelp, seagrass) use the
 * water block's id; cave-filled air uses stone's. Colours come from {@link StateColors}.
 */
public final class NodeMesh {
    /** Quad ranges: 2 per direction, main then border. */
    public static final int RANGES = 12;
    /** The length of {@link #caves}. */
    static final int CAVES = 9;
    /** Quad word 0: the face lies on the voxel's side opposite its direction and looks into the voxel. */
    static final int INSIDE = 1 << 28;
    /** Quad word 1: a level-0 up face with a plant on it. */
    static final int PLANTED = 1 << 31;

    public final long key;
    public final int level;
    public final int x;
    public final int y;
    public final int z;
    /** The residency's version of the node this was meshed from; an older one than the residency's is stale. */
    public final long version;
    /** 2 ints a quad, exactly {@link #quadCount} quads long. */
    public final int[] quads;
    public final int quadCount;
    public final int[] rangeStart;
    public final int[] rangeCount;
    /** Per range: how many of its quads, from its start, are opaque (the rest are translucent). */
    public final int[] rangeOpaque;
    /** The caves' first quad, the walls' quads, the opaque ones of them, and the ends' quads by direction; all 0 without. */
    final int[] caves;
    public final int[] palette;
    /**
     * The geometry's bounding box in voxels from the node's origin, min x, y, z then max x, y, z (exclusive, 0 to 32);
     * all 0 when there are no quads.
     */
    public final int[] box;
    /** Dark air was opened in the node or right beside it ({@link DarkAir}): the mesh depends on all 26 nodes around it, not only on the six next door. */
    final boolean opened;
    /** Meshing time on the mesher thread, nanoseconds (decoding the node and its neighbours included). */
    public final long nanos;
    /** Quads of the cave-filled or dark parts: faces whose voxel in front has sky light 0 (for the statistics). */
    public final int darkQuads;

    NodeMesh(long key, long version, int[] quads, int quadCount, int[] rangeStart, int[] rangeCount, int[] rangeOpaque, int[] caves, int[] palette, int[] box,
             boolean opened, long nanos, int darkQuads) {
        this.key = key;
        this.level = Node.keyLevel(key);
        this.x = Node.keyX(key);
        this.y = Node.keyY(key);
        this.z = Node.keyZ(key);
        this.version = version;
        this.quads = quads;
        this.quadCount = quadCount;
        this.rangeStart = rangeStart;
        this.rangeCount = rangeCount;
        this.rangeOpaque = rangeOpaque;
        this.caves = caves;
        this.palette = palette;
        this.box = box;
        this.opened = opened;
        this.nanos = nanos;
        this.darkQuads = darkQuads;
    }

    /** The mesh of a node that has no faces, or failed. */
    static NodeMesh empty(long key, long version) {
        return new NodeMesh(key, version, new int[0], 0, new int[RANGES], new int[RANGES], new int[RANGES], new int[CAVES], new int[0], new int[6], false, 0, 0);
    }

    public boolean empty() {
        return quadCount == 0;
    }

    /**
     * This mesh without its quads, for the render thread once they are on the GPU ({@link FarGpuBuffers}): the counts,
     * ranges, palette and box stay, {@link #quads} is null.
     */
    NodeMesh stub() {
        return new NodeMesh(key, version, null, quadCount, rangeStart, rangeCount, rangeOpaque, caves, palette, box, opened, nanos, darkQuads);
    }

    /** The quads went to the GPU and aren't held here any more ({@link #stub}). */
    boolean stubbed() {
        return quads == null && quadCount > 0;
    }

    /** Bytes of quads and palette (what the GPU buffers will hold for it, without its record). */
    public long bytes() {
        return quadCount * 8L + palette.length * 4L;
    }

    /** The room it takes in the GPU's geometry buffer, in {@link GeometryRuns} units. */
    int units() {
        return GeometryRuns.units(quadCount * 2 + palette.length);
    }

    public int translucentQuads() {
        int n = caves[1] - caves[2];
        for (int r = 0; r < RANGES; r++) {
            n += rangeCount[r] - rangeOpaque[r];
        }
        return n;
    }

    public int borderQuads() {
        int n = 0;
        for (int r = 1; r < RANGES; r += 2) {
            n += rangeCount[r];
        }
        return n;
    }

    // The quad layout (see the class comment)

    static int word0(int x, int y, int z, int width, int height, int direction) {
        return x | y << 5 | z << 10 | (width - 1) << 15 | (height - 1) << 20 | direction << 25;
    }

    static int word1(int paletteIndex, int light) {
        return paletteIndex | light << 14;
    }

    public static int quadX(int word0) {
        return word0 & 31;
    }

    public static int quadY(int word0) {
        return word0 >> 5 & 31;
    }

    public static int quadZ(int word0) {
        return word0 >> 10 & 31;
    }

    public static int quadWidth(int word0) {
        return (word0 >> 15 & 31) + 1;
    }

    public static int quadHeight(int word0) {
        return (word0 >> 20 & 31) + 1;
    }

    public static int quadDirection(int word0) {
        return word0 >> 25 & 7;
    }

    public static int quadPalette(int word1) {
        return word1 & 0x3FFF;
    }

    public static int quadLight(int word1) {
        return word1 >> 14 & 0xFF;
    }

    public static int paletteState(int entry) {
        return entry & 0xFFFFF;
    }

    public static int paletteBiome(int entry) {
        return entry >>> 20;
    }

    static int paletteEntry(int state, int biome) {
        return state & 0xFFFFF | biome << 20;
    }
}
