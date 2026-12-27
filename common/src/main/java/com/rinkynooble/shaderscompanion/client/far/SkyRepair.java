package com.rinkynooble.shaderscompanion.client.far;

/**
 * Sky light repair: a world's saved light can be incomplete, leaving air with sky light 0 right next to sunlit
 * air, which the light engine never does (through air and decorations, sky light drops by at most 1 a block). Lost
 * Cities' highways show it: a deck along a chunk row whose light came in from one side only, 0 under its other, open
 * edge. The far mesher takes air with sky light 0 for a closed cave ({@link VoxelClass#FILL})
 * and closed it with stone, a grey wall under the deck as far as the far terrain reached.
 * <p>
 * When a section is stored for the first time, its clear voxels (air and decorations, {@link FarNodes#CLEAR}) take at least the sky light
 * of a clear neighbour less one, spread through the section as the light engine spreads it, from its own lit voxels
 * and from the stored sections around it that are in memory ({@link #own}); then those stored sections take the same
 * from it ({@link #push}), so the order sections arrive in doesn't matter while both are in memory. Light only goes up,
 * and only where the rule was broken, so a correctly lit section is left exactly as it was. The repair stays inside one
 * section at a time (a voxel raised next to a further section doesn't carry on into it). The section's stored hash stays
 * the hash of what was captured, as with {@link HiddenVoxels}.
 * <p>
 * A section stored again keeps the light it was captured with. Its world has changed, and what is stored around it may be
 * from before: under a new roof, the daylight still stored beside it would light it again, and it in turn the next. Where
 * its light went down, the sections that may hold light from it are copied again ({@link #wentDown}). Worker thread only.
 */
final class SkyRepair {
    /** For the tests: no repair, as where the sections next to each other are never in memory together. */
    static volatile boolean off;
    private final FarNodes nodes;
    /** The voxels whose light went up and whose neighbours haven't been looked at since (each in it at most once). */
    private final int[] queue = new int[4096];
    private final boolean[] queued = new boolean[4096];
    private int head;
    private int count;
    /** Per voxel of the section at hand: clear. */
    private final boolean[] clear = new boolean[4096];
    /** The light of the section at hand before the repair, to count what changed. */
    private final byte[] before = new byte[4096];
    /** A stored neighbour section copied out of its node for {@link #push}. */
    private final int[] otherIds = new int[4096];
    private final byte[] otherLight = new byte[4096];

    SkyRepair(FarNodes nodes) {
        this.nodes = nodes;
    }

    private boolean clearId(int id) {
        return (nodes.flags(id) & FarNodes.CLEAR) != 0;
    }

    /**
     * Repairs the sky light of a section about to be stored ({@code ids} and {@code light} in vanilla's order, x
     * fastest, then z, then y; light in place) from its own voxels and the stored sections around it in memory.
     * Returns the voxels raised.
     */
    int own(int sx, int sy, int sz, int[] ids, byte[] light) {
        if (off || !prepare(ids, light)) {
            return 0;
        }
        for (int i = 0; i < 4096; i++) {
            if (clear[i] && (light[i] & 0xFF) >> 4 >= 2) {
                enqueue(i);
            }
        }
        for (int face = 0; face < 6; face++) {
            int axis = face >> 1;
            int d = (face & 1) != 0 ? 1 : -1;
            int nsx = sx + (axis == 0 ? d : 0);
            int nsy = sy + (axis == 1 ? d : 0);
            int nsz = sz + (axis == 2 ? d : 0);
            Node n = storedInMemory(nsx, nsy, nsz);
            if (n == null) {
                continue;
            }
            int ox = (nsx & 1) * 16;
            int oy = (nsy & 1) * 16;
            int oz = (nsz & 1) * 16;
            int inside = d > 0 ? 15 : 0;
            int across = d > 0 ? 0 : 15;
            for (int a = 0; a < 16; a++) {
                for (int b = 0; b < 16; b++) {
                    int i = index(axis, inside, a, b);
                    if (!clear[i]) {
                        continue;
                    }
                    int u = Node.index(ox + coordX(axis, across, a), oy + coordY(axis, across, a, b), oz + coordZ(axis, across, b));
                    if (clearId(n.state(u))) {
                        raise(i, spread(n.light(u) >> 4, axis == 1 && d > 0), light);
                    }
                }
            }
        }
        return relax(light);
    }

    /**
     * After a section is stored ({@code ids} and {@code light} as stored): the stored sections around it that are in
     * memory take its sky light less one where theirs is lower, spread through each of them; their nodes are marked
     * changed (written, folded into the coarser levels and meshed again). Returns the voxels raised.
     */
    int push(int sx, int sy, int sz, int[] ids, byte[] light, long now) {
        int raised = 0;
        if (off) {
            return 0;
        }
        for (int face = 0; face < 6; face++) {
            int axis = face >> 1;
            int d = (face & 1) != 0 ? 1 : -1;
            int nsx = sx + (axis == 0 ? d : 0);
            int nsy = sy + (axis == 1 ? d : 0);
            int nsz = sz + (axis == 2 ? d : 0);
            Node n = storedInMemory(nsx, nsy, nsz);
            // First only whether the face breaks the rule anywhere (it seldom does)
            if (n == null || !brokenAcross(axis, d, ids, light, n, (nsx & 1) * 16, (nsy & 1) * 16, (nsz & 1) * 16)) {
                continue;
            }
            int from = Node.index((nsx & 1) * 16, (nsy & 1) * 16, (nsz & 1) * 16);
            for (int k = 0; k < 4096; k++) {
                int at = from + inNode(k);
                otherIds[k] = n.state(at);
                otherLight[k] = (byte) n.light(at);
            }
            if (!prepare(otherIds, otherLight)) {
                continue;
            }
            for (int a = 0; a < 16; a++) {
                for (int b = 0; b < 16; b++) {
                    int i = index(axis, d > 0 ? 15 : 0, a, b);
                    if (clearId(ids[i])) {
                        raise(index(axis, d > 0 ? 0 : 15, a, b), spread((light[i] & 0xFF) >> 4, axis == 1 && d < 0), otherLight);
                    }
                }
            }
            int changed = relax(otherLight);
            if (changed == 0) {
                continue;
            }
            nodes.expand(n);
            for (int k = 0; k < 4096; k++) {
                if (otherLight[k] != before[k]) {
                    n.light[from + inNode(k)] = otherLight[k];
                }
            }
            nodes.changedVoxels(n, now);
            raised += changed;
        }
        return raised;
    }

    /**
     * Before a section is stored again ({@code own} still holds its last copy): where its sky light went down, as under a new
     * roof, a stored section beside it may still hold light that came from here. One that is brighter than it can be beside
     * the new light is marked stale: it is stored in full the next time it is copied or imported, and the main thread is asked
     * to copy it. Returns the sections marked.
     */
    int wentDown(int sx, int sy, int sz, Node own, int[] ids, byte[] light) {
        int marked = 0;
        for (int face = 0; !off && face < 6; face++) {
            int axis = face >> 1;
            int d = (face & 1) != 0 ? 1 : -1;
            int nsx = sx + (axis == 0 ? d : 0);
            int nsy = sy + (axis == 1 ? d : 0);
            int nsz = sz + (axis == 2 ? d : 0);
            int slot = Node.sectionSlot(nsx, nsy, nsz);
            int from = Node.index((sx & 1) * 16, (sy & 1) * 16, (sz & 1) * 16);
            int across = Node.index((nsx & 1) * 16, (nsy & 1) * 16, (nsz & 1) * 16);
            Node beside = null;
            for (int m = 0; m < 256; m++) {
                int i = index(axis, d > 0 ? 15 : 0, m & 15, m >> 4);
                int before = own.light(from + inNode(i)) >> 4;
                int now = (light[i] & 0xFF) >> 4;
                if (before < now + 2 || !clearId(ids[i])) {
                    continue;
                }
                if (beside == null) {
                    beside = nodes.levelZeroIfStored(nsx >> 1, nsy >> 1, nsz >> 1);
                    if (beside == null || beside.sectionHash[slot] == 0 || beside.sectionHash[slot] == FarNodes.STALE) {
                        break;
                    }
                }
                int u = across + inNode(index(axis, d > 0 ? 0 : 15, m & 15, m >> 4));
                int theirs = beside.light(u) >> 4;
                if (clearId(beside.state(u)) && theirs >= now + 2 && theirs <= spread(before, axis == 1 && d < 0)) {
                    nodes.markStale(beside, slot, nsx, nsy, nsz);
                    marked++;
                    break;
                }
            }
        }
        return marked;
    }

    /** Where a section's voxel lies in its node, from the section's first one on. */
    private static int inNode(int k) {
        return Node.index(k & 15, k >> 8, k >> 4 & 15);
    }

    /**
     * Whether a section's face in direction {@code d} along the axis has a clear voxel whose sky light should have raised
     * the one across it, in the section that starts at (ox, oy, oz) of the node {@code n}.
     */
    private boolean brokenAcross(int axis, int d, int[] ids, byte[] light, Node n, int ox, int oy, int oz) {
        int inside = d > 0 ? 15 : 0;
        int across = d > 0 ? 0 : 15;
        for (int a = 0; a < 16; a++) {
            for (int b = 0; b < 16; b++) {
                int i = index(axis, inside, a, b);
                int s = spread((light[i] & 0xFF) >> 4, axis == 1 && d < 0);
                if (s < 1 || !clearId(ids[i])) {
                    continue;
                }
                int u = Node.index(ox + coordX(axis, across, a), oy + coordY(axis, across, a, b), oz + coordZ(axis, across, b));
                if (clearId(n.state(u)) && n.light(u) >> 4 < s) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A level-0 node in memory holding a stored copy of the section, or null. */
    private Node storedInMemory(int sx, int sy, int sz) {
        Node n = nodes.peek(0, sx >> 1, sy >> 1, sz >> 1);
        return n != null && n.sectionHash[Node.sectionSlot(sx, sy, sz)] != 0 ? n : null;
    }

    /**
     * Marks the clear voxels, keeps the light as it was and empties the queue; false when no clear voxel is dark
     * enough to be raised (13 or less), which is most sections: open sky, solid rock.
     */
    private boolean prepare(int[] ids, byte[] light) {
        boolean any = false;
        for (int i = 0; i < 4096; i++) {
            boolean c = clearId(ids[i]);
            clear[i] = c;
            any |= c && (light[i] & 0xFF) >> 4 <= 13;
        }
        if (!any) {
            return false;
        }
        System.arraycopy(light, 0, before, 0, 4096);
        head = 0;
        count = 0;
        return true;
    }

    private void enqueue(int i) {
        if (!queued[i]) {
            queued[i] = true;
            queue[(head + count++) & 4095] = i;
        }
    }

    /** Raises a clear voxel's sky light to {@code sky} if it is lower, and queues it. */
    private void raise(int i, int sky, byte[] light) {
        if (sky <= 0 || !clear[i]) {
            return;
        }
        int l = light[i] & 0xFF;
        if (l >> 4 >= sky) {
            return;
        }
        light[i] = (byte) (sky << 4 | l & 15);
        enqueue(i);
    }

    /** Spreads the queued voxels' light through the section; returns the voxels whose light changed. */
    private int relax(byte[] light) {
        while (count > 0) {
            int i = queue[head];
            head = head + 1 & 4095;
            count--;
            queued[i] = false;
            int own = (light[i] & 0xFF) >> 4;
            int s = own - 1;
            int x = i & 15;
            int z = i >> 4 & 15;
            int y = i >> 8;
            if (y > 0) {
                raise(i - 256, spread(own, true), light);
            }
            if (s <= 0) {
                continue;
            }
            if (x > 0) {
                raise(i - 1, s, light);
            }
            if (x < 15) {
                raise(i + 1, s, light);
            }
            if (z > 0) {
                raise(i - 16, s, light);
            }
            if (z < 15) {
                raise(i + 16, s, light);
            }
            if (y < 15) {
                raise(i + 256, s, light);
            }
        }
        int changed = 0;
        for (int i = 0; i < 4096; i++) {
            if (light[i] != before[i]) {
                changed++;
            }
        }
        return changed;
    }

    /** The sky light a clear voxel passes to a clear neighbour: one less, but full sky light straight down stays full. */
    private static int spread(int sky, boolean down) {
        return down && sky == 15 ? 15 : sky - 1;
    }

    /** A voxel of a section's face: {@code layer} along the axis, (a, b) across it, as {@link HiddenVoxels} walks faces. */
    private static int index(int axis, int layer, int a, int b) {
        return coordX(axis, layer, a) + 16 * (coordZ(axis, layer, b) + 16 * coordY(axis, layer, a, b));
    }

    private static int coordX(int axis, int layer, int a) {
        return axis == 0 ? layer : a;
    }

    private static int coordY(int axis, int layer, int a, int b) {
        return axis == 1 ? layer : axis == 0 ? a : b;
    }

    private static int coordZ(int axis, int layer, int b) {
        return axis == 2 ? layer : b;
    }
}
