package com.rinkynooble.shaderscompanion.client.far;

import java.util.Arrays;

/**
 * Finds the dark air ({@link VoxelClass#FILL}) that isn't filled after all, because the world's light is broken there: at
 * the edge of generated land the game keeps a chunk complete beside one it hasn't lit yet, and that chunk's light from
 * that side never came in. A highway's deck along such a chunk row is dark under its open side, and would be closed with a
 * stone wall. The store repairs such light only from a neighbour section in memory at the time ({@link SkyRepair}), so it
 * can stay broken beside a neighbour that is stored, and it can't be repaired from one that isn't.
 * <p>
 * Dark air is opened where it lies beside a voxel that {@link #opens} it, horizontally (unknown below is the world's
 * bottom, not unlit terrain), and from there through dark air as far as sky light reaches ({@link #REACH} blocks). That
 * goes on from node to node, so it is looked for in the 64 x 64 x 64 voxels around a node, half of each node around it:
 * two nodes side by side say the same of every voxel, and neither walls off nor leaves a hole in front of what the other
 * takes otherwise.
 */
final class DarkAir {
    /** How far into dark air, in blocks, the light that is missing might have reached (sky light's 14). */
    static final int REACH = 14;
    /**
     * By level, the sky light from which air is too bright to lie beside dark air. Through air it drops by at most 1 a
     * block, so at level 0 that is 2; a coarser voxel holds the brightest of its blocks, up to its size further on, and some
     * of them round a corner. From level 4 on a voxel is wider than light reaches, so any light may end in it.
     */
    private static final int[] TOO_BRIGHT = {2, 4, 8, 12};
    /** Voxels taken from the nodes around, on every side. */
    private static final int MARGIN = Node.SIZE / 2;
    private static final int SPAN = Node.SIZE + 2 * MARGIN;
    /** The bits of a row that are the node's own. */
    private static final long OWN = 0xFFFF_FFFFL << MARGIN;

    // A bit a voxel: row z + 64 y, bit x, the node's first voxel at (16, 16, 16)
    private final long[] dark = new long[SPAN * SPAN];
    private final long[] openers = new long[SPAN * SPAN];
    private long[] open = new long[SPAN * SPAN];
    private long[] spread = new long[SPAN * SPAN];

    /**
     * Whether a voxel opens the dark air beside it: unknown terrain (once it is stored, the nodes beside it are meshed
     * again with it), or air too bright to lie beside dark air ({@link #TOO_BRIGHT}).
     */
    static boolean opens(int voxelClass, int light, int level) {
        return voxelClass == VoxelClass.UNKNOWN || voxelClass == VoxelClass.AIR && level < TOO_BRIGHT.length && (light & 0xF0) >> 4 >= TOO_BRIGHT[level];
    }

    /**
     * Looks for opened dark air in and around a node; returns whether there is any in the node or right beside it.
     *
     * @param around the outlines of the node and the 26 around it, by {@link MeshJob#around}
     */
    boolean find(NodeOutline[] around, int level) {
        boolean any = around[MeshJob.SELF].hasDark();
        for (int d = 0; d < 6 && !any; d++) {
            any = around[MeshJob.beside(d)].hasDark();
        }
        if (!any) {
            return false;
        }
        int reach = Math.max(1, (REACH + (1 << level) - 1) >> level);
        // The rows that matter: the voxels right beside the node, as far from them as the opening goes, and what opens those
        int from = MARGIN - reach - 1;
        int to = MARGIN + Node.SIZE + reach + 1;
        gather(around, from, to);
        if (!start(from + 1, to - 1)) {
            return false;
        }
        for (int step = 1; step < reach && spread(from + 1, to - 1); step++) {
            long[] before = open;
            open = spread;
            spread = before;
        }
        return nearby();
    }

    /** Takes the rows from {@code from} to {@code to}, both ways, out of the outlines. */
    private void gather(NodeOutline[] around, int from, int to) {
        for (int y = from; y < to; y++) {
            int dy = Math.floorDiv(y - MARGIN, Node.SIZE);
            for (int z = from; z < to; z++) {
                int dz = Math.floorDiv(z - MARGIN, Node.SIZE);
                int row = (y - MARGIN & 31) * Node.SIZE + (z - MARGIN & 31);
                int node = MeshJob.around(0, dy, dz);
                int at = y * SPAN + z;
                dark[at] = join(around[node - 1].dark[row], around[node].dark[row], around[node + 1].dark[row]);
                openers[at] = join(around[node - 1].openers[row], around[node].openers[row], around[node + 1].openers[row]);
            }
        }
    }

    /** A row of three nodes: the upper half of the first's bits, the second's, the lower half of the third's. */
    private static long join(int west, int middle, int east) {
        return west >>> MARGIN | (middle & 0xFFFF_FFFFL) << MARGIN | (long) east << MARGIN + Node.SIZE;
    }

    /** Opens the dark air beside what opens it; returns whether there is any. */
    private boolean start(int from, int to) {
        Arrays.fill(open, 0);
        Arrays.fill(spread, 0);
        long any = 0;
        for (int y = from; y < to; y++) {
            for (int at = y * SPAN + from; at < y * SPAN + to; at++) {
                long o = openers[at];
                open[at] = dark[at] & (o << 1 | o >>> 1 | openers[at - 1] | openers[at + 1]);
                any |= open[at];
            }
        }
        return any != 0;
    }

    /** One voxel further through dark air, into {@link #spread}; returns whether that opened any more. */
    private boolean spread(int from, int to) {
        long more = 0;
        for (int y = from; y < to; y++) {
            for (int at = y * SPAN + from; at < y * SPAN + to; at++) {
                long o = open[at];
                spread[at] = o | dark[at] & (o << 1 | o >>> 1 | open[at - 1] | open[at + 1] | open[at - SPAN] | open[at + SPAN]);
                more |= spread[at] ^ o;
            }
        }
        return more != 0;
    }

    /** Whether a voxel of the node or one right beside it is opened. */
    private boolean nearby() {
        int last = MARGIN + Node.SIZE;
        long any = 0;
        for (int y = MARGIN; y < last; y++) {
            for (int z = MARGIN; z < last; z++) {
                any |= open[y * SPAN + z] & (OWN | OWN << 1 | OWN >>> 1);
            }
            any |= (open[y * SPAN + MARGIN - 1] | open[y * SPAN + last]) & OWN;
            any |= (open[(MARGIN - 1) * SPAN + y] | open[last * SPAN + y]) & OWN;
        }
        return any != 0;
    }

    /** The opened voxels of the node in a row (z + 32 y), a bit each by x. */
    int row(int row) {
        return (int) (open[(MARGIN + (row >> 5)) * SPAN + MARGIN + (row & 31)] >>> MARGIN);
    }

    /** A neighbour's face layer towards the node with its opened voxels as air: the same one when there are none. */
    short[] layer(int d, short[] layer) {
        short[] out = null;
        int across = (d & 1) == 1 ? MARGIN + Node.SIZE : MARGIN - 1;
        for (int m = 0; m < 1024; m++) {
            int u = MARGIN + (m & 31);
            int v = MARGIN + (m >> 5);
            int x = d < 4 ? u : across;
            int y = d < 2 ? across : v;
            int z = d < 2 ? v : d < 4 ? across : u;
            if ((open[y * SPAN + z] >>> x & 1) == 0) {
                continue;
            }
            if (out == null) {
                out = new short[1024];
                if (layer.length == 1) {
                    Arrays.fill(out, layer[0]);
                } else {
                    System.arraycopy(layer, 0, out, 0, 1024);
                }
            }
            out[m] = VoxelRules.withClass(out[m], VoxelClass.AIR);
        }
        return out == null ? layer : out;
    }
}
