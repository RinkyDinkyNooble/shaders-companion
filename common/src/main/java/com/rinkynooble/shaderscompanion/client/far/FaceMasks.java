package com.rinkynooble.shaderscompanion.client.far;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;

/**
 * Which border voxels of the nodes outside the cache are open, so that {@link CoarseLevels}' exposure test at a node's
 * border sees the node next door after it has left memory: per face (west, east, down, up, north, south: the layer x 0,
 * x 31, y 0, y 31, z 0, z 31) 1,024 bits, 768 bytes a node, for the {@link #MOST} nodes used last. Kept when a node
 * leaves the cache, read from the disk only for nodes not seen this session (reading them all made an import a third
 * slower), and forgotten when one enters the cache, where it may change. Worker thread only.
 */
final class FaceMasks {
    private static final int MOST = 8192;
    /** For a node that isn't stored. */
    private static final long[] NONE = new long[0];

    private final FarNodes nodes;
    private final Long2ObjectLinkedOpenHashMap<long[]> masks = new Long2ObjectLinkedOpenHashMap<>();

    // Statistics: found here, read from the disk, kept as a node left the cache
    long hits;
    long reads;
    long kept;

    FaceMasks(FarNodes nodes) {
        this.nodes = nodes;
    }

    /** The masks of a node outside the cache, read from the disk the first time; null when none is stored. */
    long[] of(int level, int x, int y, int z) {
        long key = Node.key(level, x, y, z);
        long[] found = masks.getAndMoveToLast(key);
        if (found != null) {
            hits++;
        } else {
            reads++;
            Node node = nodes.stored.load(key);
            found = node == null ? NONE : masksOf(node);
            put(key, found);
        }
        return found == NONE ? null : found;
    }

    /** A node leaves the cache. */
    void keep(Node node) {
        if (node.level < Node.LEVELS - 1 && node.known > 0) {
            put(node.key, masksOf(node));
            kept++;
        }
    }

    void forget(long key) {
        masks.remove(key);
    }

    private void put(long key, long[] value) {
        masks.putAndMoveToLast(key, value);
        if (masks.size() > MOST) {
            masks.removeFirst();
        }
    }

    private long[] masksOf(Node node) {
        long[] out = new long[6 * 16];
        for (int a = 0; a < Node.SIZE; a++) {
            for (int b = 0; b < Node.SIZE; b++) {
                int bit = a * 32 + b;
                setOpen(out, 0, bit, node, Node.index(0, a, b));
                setOpen(out, 1, bit, node, Node.index(31, a, b));
                setOpen(out, 2, bit, node, Node.index(a, 0, b));
                setOpen(out, 3, bit, node, Node.index(a, 31, b));
                setOpen(out, 4, bit, node, Node.index(a, b, 0));
                setOpen(out, 5, bit, node, Node.index(a, b, 31));
            }
        }
        return out;
    }

    private void setOpen(long[] out, int face, int bit, Node node, int i) {
        if ((nodes.flags(node.state(i)) & (FarNodes.OPEN | FarNodes.THIN)) != 0) {
            int at = face * 1024 + bit;
            out[at >> 6] |= 1L << (at & 63);
        }
    }
}
