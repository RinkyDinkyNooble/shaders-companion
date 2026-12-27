package com.rinkynooble.shaderscompanion.client.far;

import java.util.function.LongUnaryOperator;

/**
 * A mesh job: what {@link NodeMesher} needs to mesh one node, made on the store's worker ({@link #make}) so the mesher
 * never touches nodes. The node itself is either a copy of its arrays (a node in the store's memory, which may be newer
 * than its disk copy), its stored blob for the mesher to decode, or its uniform values. Of each of the 26 nodes around it
 * at its level it has the outline ({@link NodeOutline}: the faces towards the node, and the dark air around it), or for
 * one that is only stored and whose outline isn't kept, its blob. Reading a blob from the region file is cheap; decoding
 * it (some 150 us) is left to the mesher, since the worker has enough to do and most resident nodes are on disk, not in
 * its cache.
 */
final class MeshJob {
    /** {@link #make}'s answer for a node that isn't stored (nothing to mesh yet). */
    static final MeshJob ABSENT = new MeshJob(0, 0);
    /** {@link #make}'s answer for a node that can't have faces (uniform air, decorations or unknown). */
    static final MeshJob EMPTY = new MeshJob(0, 0);

    /** A node around the job's as stored on disk: the blob to decode, and its change stamp for {@link NodeOutlines}. */
    record Blob(long key, long stamp, byte[] blob) {
    }

    /** The node itself in {@link #around}. */
    static final int SELF = around(0, 0, 0);

    final long key;
    final int level;
    final long version;
    /** The node's change stamp, under which its outline is kept ({@link NodeOutlines}). */
    long stamp;
    /** The node from memory: its arrays (from the mesher's {@link FarMesher.Pool}, given back once meshed), or null. */
    int[] state;
    byte[] light;
    short[] biome;
    /** The node as stored on disk, or null. */
    byte[] blob;
    /** The node's uniform values (when it has no arrays and no blob, or its biomes are uniform). */
    int uniformState;
    byte uniformLight;
    short uniformBiome;
    /** The nodes around it by {@link #around}, each a {@link NodeOutline} or a {@link Blob}; none for the node itself. */
    final Object[] neighbours = new Object[27];
    /** The space under wide roofs around it ({@link DarkAir#find}), or null when there is none. */
    long[] roofed;
    /** What its states count as, and whether dark air is filled (the store's dimension). */
    VoxelRules rules;
    /** Whether the mesh gets its caves too ({@link NodeMesh#caves}: a node around the chunk terrain's edge). */
    boolean caves;
    /** The level's build height: what is unknown from here up is open sky. */
    int buildHeight = Integer.MAX_VALUE;
    /** Where the result goes (a residency; null for the mesh map, which meshes inline). */
    FarResidency sink;

    MeshJob(long key, long version) {
        this.key = key;
        this.level = Node.keyLevel(key);
        this.version = version;
    }

    /** The place in {@link #neighbours} of the node this many nodes away, -1 to 1 each way. */
    static int around(int dx, int dy, int dz) {
        return dx + 1 + 3 * (dz + 1) + 9 * (dy + 1);
    }

    /** The place in {@link #neighbours} of the node next door in a direction. */
    static int beside(int d) {
        return around(NodeSides.STEP_X[d], NodeSides.STEP_Y[d], NodeSides.STEP_Z[d]);
    }

    /**
     * Makes the job for a node (worker thread): {@link #ABSENT} when it isn't stored, {@link #EMPTY} when it is uniform
     * and can't have faces. {@code stamps} gives a node's change stamp (the same base for every node that hasn't
     * changed since the residency started).
     */
    static MeshJob make(FarNodes store, long key, long version, LongUnaryOperator stamps, NodeOutlines outlines, RoofedSpace roofs, FarMesher.Pool pool) {
        // Water's and stone's ids first: they may be new, and the classes must cover them
        int waterId = store.waterId();
        int stoneId = store.stoneId();
        byte[] classes = store.meshClasses();
        MeshJob job = new MeshJob(key, version);
        job.stamp = stamps.applyAsLong(key);
        job.rules = new VoxelRules(classes, store.states.size(), store.caveFill, waterId, stoneId);
        job.buildHeight = store.maxY;
        Node node = store.peek(key);
        if (node != null) {
            if (node.known == 0) {
                return EMPTY;
            }
            job.copy(node, pool);
        } else {
            EncodedNode encoded = store.stored.encoded(key);
            if (encoded == null) {
                return ABSENT;
            }
            job.take(encoded);
        }
        if (job.state == null && job.blob == null && !VoxelClass.draws(job.rules.classOf(job.uniformState, job.uniformLight))) {
            return EMPTY;
        }
        job.roofed = store.caveFill ? roofs.in(RoofedSpace.nodeFor(key)) : null;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx != 0 || dy != 0 || dz != 0) {
                        job.neighbours[around(dx, dy, dz)] = job.neighbour(store, dx, dy, dz, stamps, outlines);
                    }
                }
            }
        }
        return job;
    }

    /** Takes a copy of a node in the store's memory. */
    private void copy(Node node, FarMesher.Pool pool) {
        if (node.compact()) {
            uniformState = node.uniformState;
            uniformLight = node.uniformLight;
        } else {
            state = pool.takeState();
            System.arraycopy(node.state, 0, state, 0, Node.VOXELS);
            light = pool.takeLight();
            System.arraycopy(node.light, 0, light, 0, Node.VOXELS);
        }
        if (node.biome != null) {
            biome = node.biome.clone();
        } else {
            uniformBiome = node.uniformBiome;
        }
    }

    /** Takes a node as it is stored. */
    private void take(EncodedNode encoded) {
        if (encoded.blob() != null) {
            blob = encoded.blob();
        } else {
            uniformState = encoded.uniformState();
            uniformLight = encoded.uniformLight();
            uniformBiome = encoded.uniformBiome();
        }
    }

    /** What {@link #neighbours} holds for the node this many nodes away. */
    private Object neighbour(FarNodes store, int dx, int dy, int dz, LongUnaryOperator stamps, NodeOutlines outlines) {
        int y = Node.keyY(key) + dy;
        if (y > Math.floorDiv(store.maxY - 1, Node.SIZE << level)) {
            return NodeOutline.SKY;
        }
        if (y < Math.floorDiv(store.minY, Node.SIZE << level)) {
            return NodeOutline.UNKNOWN;
        }
        long beside = Node.key(level, Node.keyX(key) + dx, y, Node.keyZ(key) + dz);
        long itsStamp = stamps.applyAsLong(beside);
        NodeOutline outline = outlines.get(beside, itsStamp);
        if (outline != null) {
            return outline;
        }
        Node node = store.peek(beside);
        if (node != null) {
            outline = node.known == 0 ? NodeOutline.UNKNOWN
                    : node.compact() ? NodeOutline.uniform(rules, level, node.uniformState, node.uniformLight)
                    : NodeOutline.of(rules, level, node.state, node.light, NodeSides.skyRow(level, y, store.maxY), null);
        } else {
            EncodedNode encoded = store.stored.encoded(beside);
            if (encoded != null && encoded.blob() != null) {
                return new Blob(beside, itsStamp, encoded.blob());
            }
            outline = encoded == null ? NodeOutline.UNKNOWN : NodeOutline.uniform(rules, level, encoded.uniformState(), encoded.uniformLight());
        }
        outlines.put(beside, itsStamp, outline);
        return outline;
    }
}
