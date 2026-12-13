package com.rinkynooble.shaderscompanion.client.far;

import java.util.function.LongUnaryOperator;

/**
 * A mesh job: what {@link NodeMesher} needs to mesh one node, made on the store's worker ({@link #make}) so the mesher
 * never touches nodes. The node itself is either a copy of its arrays (a node in the store's memory, which may be newer
 * than its disk copy), its stored blob for the mesher to decode, or its uniform values; each of the six neighbours at
 * the same level is either its face layer ({@link VoxelRules}; read here from a node in memory, or a uniform one), its
 * blob (the mesher decodes it, or finds its layers in its cache by the blob's stamp), or unknown. Reading a blob from
 * the region file is cheap; decoding it (some 150 us) is left to the mesher, since the worker has enough to do and most
 * resident nodes are on disk, not in its cache.
 */
final class MeshJob {
    /** {@link #make}'s answer for a node that isn't stored (nothing to mesh yet). */
    static final MeshJob ABSENT = new MeshJob(0, 0);
    /** {@link #make}'s answer for a node that can't have faces (uniform air, decorations or unknown). */
    static final MeshJob EMPTY = new MeshJob(0, 0);

    /** A neighbour or the node itself as stored on disk: the blob to decode, and its change stamp for the mesher's cache. */
    record Blob(long key, long stamp, byte[] blob) {
    }

    final long key;
    final int level;
    final long version;
    /** The node from memory: its arrays (from the mesher's {@link FarMesher.Pool}, given back once meshed), or null. */
    int[] state;
    byte[] light;
    short[] biome;
    /** The node as stored on disk, or null. */
    Blob blob;
    /** The node's uniform values (when it has no arrays and no blob, or its biomes are uniform). */
    int uniformState;
    byte uniformLight;
    short uniformBiome;
    /** By Direction ordinal: short[] (a face layer, 1,024 values or 1 for a uniform layer) or {@link Blob}. */
    final Object[] neighbours = new Object[6];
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

    /**
     * Makes the job for a node (worker thread): {@link #ABSENT} when it isn't stored, {@link #EMPTY} when it is uniform
     * and can't have faces. {@code stamps} gives a node's change stamp (the same base for every node that hasn't
     * changed since the residency started).
     */
    static MeshJob make(FarNodes store, long key, long version, LongUnaryOperator stamps, FarMesher.Pool pool) {
        // Water's and stone's ids first: they may be new, and the classes must cover them
        int waterId = store.waterId();
        int stoneId = store.stoneId();
        byte[] classes = store.meshClasses();
        MeshJob job = new MeshJob(key, version);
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
            job.take(encoded, stamps);
        }
        if (job.state == null && job.blob == null && !VoxelClass.draws(job.rules.classOf(job.uniformState, job.uniformLight))) {
            return EMPTY;
        }
        for (int d = 0; d < 6; d++) {
            job.neighbours[d] = job.neighbour(store, d, stamps);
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
    private void take(EncodedNode encoded, LongUnaryOperator stamps) {
        if (encoded.blob() != null) {
            blob = new Blob(key, stamps.applyAsLong(key), encoded.blob());
        } else {
            uniformState = encoded.uniformState();
            uniformLight = encoded.uniformLight();
            uniformBiome = encoded.uniformBiome();
        }
    }

    /** What {@link #neighbours} holds for a direction. */
    private Object neighbour(FarNodes store, int d, LongUnaryOperator stamps) {
        int y = Node.keyY(key) + NodeSides.STEP_Y[d];
        if (y > Math.floorDiv(store.maxY - 1, Node.SIZE << level)) {
            // Above the build height: open sky
            return VoxelRules.SKY_LAYER;
        }
        if (y < Math.floorDiv(store.minY, Node.SIZE << level)) {
            return VoxelRules.UNKNOWN_LAYER;
        }
        long beside = Node.key(level, Node.keyX(key) + NodeSides.STEP_X[d], y, Node.keyZ(key) + NodeSides.STEP_Z[d]);
        Node node = store.peek(beside);
        if (node != null) {
            return node.known == 0 ? VoxelRules.UNKNOWN_LAYER
                    : node.compact() ? new short[]{rules.layerValue(node.uniformState, node.uniformLight)}
                    : rules.layer(node.state, node.light, NodeSides.OPPOSITE[d], NodeSides.skyRow(level, y, store.maxY));
        }
        EncodedNode encoded = store.stored.encoded(beside);
        return encoded == null ? VoxelRules.UNKNOWN_LAYER
                : encoded.blob() != null ? new Blob(beside, stamps.applyAsLong(beside), encoded.blob())
                : new short[]{rules.layerValue(encoded.uniformState(), encoded.uniformLight())};
    }
}
