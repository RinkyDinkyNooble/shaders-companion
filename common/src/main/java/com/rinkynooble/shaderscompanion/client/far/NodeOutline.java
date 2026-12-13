package com.rinkynooble.shaderscompanion.client.far;

import java.util.Arrays;

/**
 * What the nodes around a node need of it to be meshed: its six face layers ({@link VoxelRules}, by side), and where its
 * dark air lies and what opens it ({@link DarkAir}), a bit a voxel: row z + 32 y, bit x. Nothing changes it once made, so
 * any thread may read it ({@link NodeOutlines} keeps them).
 */
final class NodeOutline {
    private static final int ROWS = Node.SIZE * Node.SIZE;
    private static final int[] NONE = new int[ROWS];
    private static final int[] ALL = new int[ROWS];

    static {
        Arrays.fill(ALL, -1);
    }

    /** A node that isn't stored, or lies below the world. */
    static final NodeOutline UNKNOWN = uniform(VoxelRules.UNKNOWN_LAYER, NONE, ALL);
    /** A node above the build height (it opens nothing: what lies beside it is as high). */
    static final NodeOutline SKY = uniform(VoxelRules.SKY_LAYER, NONE, NONE);

    final short[][] layers;
    /** The voxels of dark air ({@link VoxelClass#FILL}). */
    final int[] dark;
    /** The voxels that open dark air beside them ({@link DarkAir#opens}). */
    final int[] openers;

    private NodeOutline(short[][] layers, int[] dark, int[] openers) {
        this.layers = layers;
        this.dark = dark;
        this.openers = openers;
    }

    private static NodeOutline uniform(short[] layer, int[] dark, int[] openers) {
        return new NodeOutline(new short[][]{layer, layer, layer, layer, layer, layer}, dark, openers);
    }

    /** A node of one state and light. */
    static NodeOutline uniform(VoxelRules rules, int level, int id, byte light) {
        int c = rules.classOf(id, light);
        return uniform(new short[]{rules.layerValue(id, light)}, c == VoxelClass.FILL ? ALL : NONE, DarkAir.opens(c, light, level) ? ALL : NONE);
    }

    /**
     * A node with arrays; unknown voxels from {@code skyRow} up are open sky.
     *
     * @param classes takes the voxels' classes, or null
     */
    static NodeOutline of(VoxelRules rules, int level, int[] state, byte[] light, int skyRow, byte[] classes) {
        int[] dark = new int[ROWS];
        int[] openers = new int[ROWS];
        for (int row = 0; row < ROWS; row++) {
            boolean sky = row >> 5 >= skyRow;
            int darkBits = 0;
            int openerBits = 0;
            for (int x = 0; x < Node.SIZE; x++) {
                int i = row << 5 | x;
                int c = rules.classOf(state[i], light[i]);
                int l = light[i];
                if (sky && c == VoxelClass.UNKNOWN) {
                    c = VoxelClass.AIR;
                    l = 0xF0;
                }
                if (classes != null) {
                    classes[i] = (byte) c;
                }
                darkBits |= c == VoxelClass.FILL ? 1 << x : 0;
                openerBits |= DarkAir.opens(c, l, level) ? 1 << x : 0;
            }
            dark[row] = darkBits;
            openers[row] = openerBits;
        }
        short[][] layers = new short[6][];
        for (int side = 0; side < 6; side++) {
            layers[side] = rules.layer(state, light, side, skyRow);
        }
        return new NodeOutline(layers, compact(dark), compact(openers));
    }

    private static int[] compact(int[] rows) {
        return Arrays.equals(rows, NONE) ? NONE : Arrays.equals(rows, ALL) ? ALL : rows;
    }

    boolean hasDark() {
        return dark != NONE;
    }

    /** Memory it takes. */
    int bytes() {
        int size = 128 + (dark != NONE && dark != ALL ? 4 * ROWS : 0) + (openers != NONE && openers != ALL ? 4 * ROWS : 0);
        for (short[] layer : layers) {
            size += 16 + 2 * layer.length;
        }
        return size;
    }
}
