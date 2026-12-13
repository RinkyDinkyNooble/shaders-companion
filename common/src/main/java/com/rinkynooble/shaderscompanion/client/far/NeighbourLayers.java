package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.Queue;
import java.util.zip.DataFormatException;

/**
 * The face layers ({@link VoxelRules}) of nodes that are only at hand as stored: decoded once and kept, by node and
 * change stamp, the least recently used going first. One thread's.
 */
final class NeighbourLayers {
    /** Damaged neighbours the log names. */
    private static final int DAMAGED_LOGGED = 16;

    private record Cached(long stamp, short[][] layers, int bytes) {
    }

    private final NodeCodec codec;
    private final long maxBytes;
    private final Queue<Long> damaged;
    private final Long2ObjectLinkedOpenHashMap<Cached> cache = new Long2ObjectLinkedOpenHashMap<>();
    private long bytes;
    private final int[] state = new int[Node.VOXELS];
    private final byte[] light = new byte[Node.VOXELS];
    private final short[] biome = new short[Node.BIOME_CELLS];
    private int damagedLogged;
    // Statistics
    long decodes;
    long hits;
    long misses;

    /** {@code damaged} takes the keys of nodes whose blobs don't decode. */
    NeighbourLayers(NodeCodec codec, long maxBytes, Queue<Long> damaged) {
        this.codec = codec;
        this.maxBytes = maxBytes;
        this.damaged = damaged;
    }

    /**
     * The layer of a stored node's side. One that doesn't decode (damaged on disk) counts as unknown terrain, so only its
     * own node stays without a mesh.
     */
    short[] of(MeshJob.Blob blob, int side, VoxelRules rules, int buildHeight) {
        long key = blob.key();
        Cached cached = cache.getAndMoveToLast(key);
        if (cached != null && cached.stamp == blob.stamp()) {
            hits++;
            return cached.layers[side];
        }
        misses++;
        Node node = new Node(Node.keyLevel(key), Node.keyX(key), Node.keyY(key), Node.keyZ(key));
        try {
            codec.decodeInto(blob.blob(), node, state, light, biome);
        } catch (DataFormatException | RuntimeException e) {
            damaged.add(key);
            if (damagedLogged < DAMAGED_LOGGED) {
                damagedLogged++;
                ShadersCompanion.LOGGER.warn("Shaders Companion far mesher: node {} {} {} at level {} doesn't decode ({}); its neighbours take it as unknown{}",
                        node.x, node.y, node.z, node.level, e.toString(), damagedLogged == DAMAGED_LOGGED ? " (no more such lines)" : "");
            }
            return VoxelRules.UNKNOWN_LAYER;
        }
        decodes++;
        return keep(node, blob.stamp(), rules, buildHeight)[side];
    }

    /** Keeps the six layers of a node that was decoded. */
    short[][] keep(Node node, long stamp, VoxelRules rules, int buildHeight) {
        short[][] layers = new short[6][];
        int size = 64;
        int skyRow = NodeSides.skyRow(node.level, node.y, buildHeight);
        for (int side = 0; side < 6; side++) {
            layers[side] = node.state == null ? new short[]{rules.layerValue(node.uniformState, node.uniformLight)} : rules.layer(node.state, node.light, side, skyRow);
            size += 16 + layers[side].length * 2;
        }
        Cached old = cache.remove(node.key);
        if (old != null) {
            bytes -= old.bytes;
        }
        cache.putAndMoveToLast(node.key, new Cached(stamp, layers, size));
        bytes += size;
        while (bytes > maxBytes && !cache.isEmpty()) {
            bytes -= cache.removeFirst().bytes;
        }
        return layers;
    }
}
