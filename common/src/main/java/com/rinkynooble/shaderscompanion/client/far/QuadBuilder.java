package com.rinkynooble.shaderscompanion.client.far;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import java.util.Arrays;

/**
 * Collects a mesh's quads and its palette, in {@link NodeMesh}'s layout. Per direction and slice, neighbouring faces
 * with the same key (palette entry, light, planted) become one rectangle ({@link #merge}).
 */
final class QuadBuilder {
    /** A face layer's slice of keys has none here. */
    static final int NO_FACE = -1;
    private static final int MOST_PALETTE = 1 << 14;

    private int[] quads = new int[1 << 14];
    private int[] sorted = new int[1 << 14];
    private int count;
    private int[] palette = new int[256];
    private int paletteSize;
    private final Int2IntOpenHashMap paletteIndex = new Int2IntOpenHashMap();
    /** The bounding box: min x, y, z, max x, y, z. */
    private final int[] box = new int[6];
    private int dark;

    QuadBuilder() {
        paletteIndex.defaultReturnValue(-1);
    }

    void clear() {
        count = 0;
        paletteSize = 0;
        paletteIndex.clear();
        dark = 0;
        Arrays.fill(box, 0, 3, Integer.MAX_VALUE);
        Arrays.fill(box, 3, 6, Integer.MIN_VALUE);
    }

    int count() {
        return count;
    }

    /** Quads in the dark: faces whose voxel in front has sky light 0. */
    int dark() {
        return dark;
    }

    /** The index of a state and biome in the palette. */
    int paletteIndex(int state, int biome) {
        int entry = NodeMesh.paletteEntry(state, biome & 0xFFF);
        int index = paletteIndex.get(entry);
        if (index >= 0) {
            return index;
        }
        if (paletteSize == MOST_PALETTE) {
            // More pairs than the quad's 14 bits (never in practice): the first entry
            return 0;
        }
        if (paletteSize == palette.length) {
            palette = Arrays.copyOf(palette, palette.length * 2);
        }
        palette[paletteSize] = entry;
        paletteIndex.put(entry, paletteSize);
        return paletteSize++;
    }

    /**
     * Merges a slice's faces into rectangles, greedily, and adds them.
     *
     * @param keys   each face's second quad word, index v * 32 + u, or {@link #NO_FACE}; cleared as they are used
     * @param inside the faces look into their voxel ({@link NodeMesh#INSIDE})
     */
    void merge(int[] keys, int direction, int slice, boolean inside) {
        for (int v = 0; v < 32; v++) {
            for (int u = 0; u < 32; u++) {
                int key = keys[v * 32 + u];
                if (key == NO_FACE) {
                    continue;
                }
                int width = 1;
                while (u + width < 32 && keys[v * 32 + u + width] == key) {
                    width++;
                }
                int height = 1;
                grow:
                while (v + height < 32) {
                    int row = (v + height) * 32 + u;
                    for (int q = row; q < row + width; q++) {
                        if (keys[q] != key) {
                            break grow;
                        }
                    }
                    height++;
                }
                for (int row = v * 32 + u; row < (v + height) * 32; row += 32) {
                    Arrays.fill(keys, row, row + width, NO_FACE);
                }
                add(direction, slice, u, v, width, height, key, inside);
                u += width - 1;
            }
        }
    }

    private void add(int direction, int slice, int u, int v, int width, int height, int key, boolean inside) {
        int plane = slice + (inside ? 1 - (direction & 1) : direction & 1);
        int x;
        int y;
        int z;
        switch (direction >> 1) {
            case 0 -> {
                x = u;
                y = slice;
                z = v;
                stretch(u, plane, v, u + width, plane, v + height);
            }
            case 1 -> {
                x = u;
                y = v;
                z = slice;
                stretch(u, v, plane, u + width, v + height, plane);
            }
            default -> {
                x = slice;
                y = v;
                z = u;
                stretch(plane, v, u, plane, v + height, u + width);
            }
        }
        if (count * 2 + 2 > quads.length) {
            quads = Arrays.copyOf(quads, quads.length * 2);
        }
        quads[count * 2] = NodeMesh.word0(x, y, z, width, height, direction) | (inside ? NodeMesh.INSIDE : 0);
        quads[count * 2 + 1] = key;
        count++;
        if ((NodeMesh.quadLight(key) & 0xF0) == 0) {
            dark++;
        }
    }

    private void stretch(int x0, int y0, int z0, int x1, int y1, int z1) {
        box[0] = Math.min(box[0], x0);
        box[1] = Math.min(box[1], y0);
        box[2] = Math.min(box[2], z0);
        box[3] = Math.max(box[3], x1);
        box[4] = Math.max(box[4], y1);
        box[5] = Math.max(box[5], z1);
    }

    /**
     * Puts the opaque quads from {@code from} on first, then the translucent ones (water, stained glass), each in their
     * order; returns the opaque count.
     */
    int opaqueFirst(int from, VoxelRules rules) {
        int opaque = 0;
        for (int q = from; q < count; q++) {
            opaque += translucent(q, rules) ? 0 : 1;
        }
        if (opaque == count - from) {
            return opaque;
        }
        if (sorted.length < quads.length) {
            sorted = new int[quads.length];
        }
        int nextOpaque = from * 2;
        int nextTranslucent = (from + opaque) * 2;
        for (int q = from; q < count; q++) {
            int at;
            if (translucent(q, rules)) {
                at = nextTranslucent;
                nextTranslucent += 2;
            } else {
                at = nextOpaque;
                nextOpaque += 2;
            }
            sorted[at] = quads[q * 2];
            sorted[at + 1] = quads[q * 2 + 1];
        }
        System.arraycopy(sorted, from * 2, quads, from * 2, (count - from) * 2);
        return opaque;
    }

    private boolean translucent(int quad, VoxelRules rules) {
        return rules.has(NodeMesh.paletteState(palette[NodeMesh.quadPalette(quads[quad * 2 + 1])]), VoxelClass.TRANSLUCENT);
    }

    int[] quads() {
        return Arrays.copyOf(quads, count * 2);
    }

    int[] palette() {
        return Arrays.copyOf(palette, paletteSize);
    }

    /** {@link NodeMesh#box}. */
    int[] box() {
        return count == 0 ? new int[6] : box.clone();
    }
}
