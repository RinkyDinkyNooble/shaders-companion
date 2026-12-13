package com.rinkynooble.shaderscompanion.client.far;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;

/**
 * The outlines of the nodes used last, by node and change stamp, so that each node is decoded or looked through once for
 * all the meshes around it. The store's worker, which makes the mesh jobs, and the mesher's thread share them.
 */
final class NodeOutlines {
    private record Kept(long stamp, NodeOutline outline, int bytes) {
    }

    private final long maxBytes;
    private final Long2ObjectLinkedOpenHashMap<Kept> kept = new Long2ObjectLinkedOpenHashMap<>();
    private long bytes;
    // Statistics
    private long hits;
    private long misses;

    NodeOutlines(long maxBytes) {
        this.maxBytes = maxBytes;
    }

    /** A node's outline as of a change stamp, or null. */
    synchronized NodeOutline get(long key, long stamp) {
        Kept found = kept.getAndMoveToLast(key);
        if (found != null && found.stamp == stamp) {
            hits++;
            return found.outline;
        }
        misses++;
        return null;
    }

    synchronized void put(long key, long stamp, NodeOutline outline) {
        int size = 64 + outline.bytes();
        Kept old = kept.putAndMoveToLast(key, new Kept(stamp, outline, size));
        bytes += size - (old != null ? old.bytes : 0);
        while (bytes > maxBytes) {
            bytes -= kept.removeFirst().bytes;
        }
    }

    synchronized String describe() {
        return String.format("outlines of nodes: %d (%.1f MB), found %d times, not found %d times", kept.size(), bytes / 1048576.0, hits, misses);
    }
}
