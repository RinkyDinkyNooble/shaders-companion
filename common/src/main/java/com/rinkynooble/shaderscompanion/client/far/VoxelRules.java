package com.rinkynooble.shaderscompanion.client.far;

/**
 * How one mesh's states are taken: the class and drawing bits of each state id ({@link MeshClasses}; ids from
 * {@link #count} on are solid), whether dark air is filled, and the states water and filled air are drawn as.
 * <p>
 * A <b>face layer</b> is one side of a node as its neighbour sees it: a value a voxel, index v * 32 + u, or a single one
 * when they are all the same. A value holds the voxel's class ({@link #layerClass}), its light and whether it is a plant.
 */
record VoxelRules(byte[] classes, int count, boolean fill, int water, int stone) {
    private static final int LAYER_PLANT = 1 << 11;
    static final short[] SKY_LAYER = {(short) (VoxelClass.AIR << 8 | 0xF0)};
    static final short[] UNKNOWN_LAYER = {(short) (VoxelClass.UNKNOWN << 8)};

    /** A voxel's class, with dark air filled. */
    int classOf(int id, int light) {
        int c = id == StateIds.UNKNOWN ? VoxelClass.UNKNOWN : id < count ? classes[id] & VoxelClass.MASK : VoxelClass.SOLID;
        return fill && c == VoxelClass.AIR && (light & 0xF0) == 0 ? VoxelClass.FILL : c;
    }

    /** Whether a state has one of {@link VoxelClass}' drawing bits. */
    boolean has(int id, int bit) {
        return id >= 0 && id < count && (classes[id] & bit) != 0;
    }

    static int layerClass(int value) {
        return value >> 8 & VoxelClass.MASK;
    }

    /** A face layer's value with another class. */
    static short withClass(int value, int voxelClass) {
        return (short) (value & ~(VoxelClass.MASK << 8) | voxelClass << 8);
    }

    static int layerLight(int value) {
        return value & 0xFF;
    }

    static boolean layerPlant(int value) {
        return (value & LAYER_PLANT) != 0;
    }

    short layerValue(int id, int light) {
        return (short) (classOf(id, light) << 8 | light & 0xFF | (has(id, VoxelClass.PLANT) ? LAYER_PLANT : 0));
    }

    /** One side of a node with arrays as a face layer; unknown voxels from {@code skyRow} up are open sky. */
    short[] layer(int[] state, byte[] light, int side, int skyRow) {
        int start = NodeSides.border(side) * NodeSides.along(side);
        int alongU = NodeSides.alongU(side);
        int alongV = NodeSides.alongV(side);
        short[] out = new short[1024];
        boolean same = true;
        for (int m = 0; m < 1024; m++) {
            int i = start + (m & 31) * alongU + (m >> 5) * alongV;
            out[m] = state[i] == StateIds.UNKNOWN && i >> 10 >= skyRow ? SKY_LAYER[0] : layerValue(state[i], light[i]);
            same &= out[m] == out[0];
        }
        return same ? new short[]{out[0]} : out;
    }
}
