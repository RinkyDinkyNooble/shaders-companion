package com.rinkynooble.shaderscompanion.client.far;

/**
 * A node's six directions (Minecraft's Direction order: down, up, north, south, west, east) over its arrays of voxels,
 * x fastest, then z, then y: what lies where in a slice across one of them. The in-plane axes are {@link NodeMesh}'s:
 * down and up u = x, v = z; north and south u = x, v = y; west and east u = z, v = y.
 */
final class NodeSides {
    static final int[] STEP_X = {0, 0, 0, 0, -1, 1};
    static final int[] STEP_Y = {-1, 1, 0, 0, 0, 0};
    static final int[] STEP_Z = {0, 0, -1, 1, 0, 0};
    static final int[] OPPOSITE = {1, 0, 3, 2, 5, 4};
    // Per axis (direction >> 1): how far apart in the arrays two voxels one step apart are, along the axis, u and v
    private static final int[] ALONG = {1024, 32, 1};
    private static final int[] ALONG_U = {1, 1, 32};
    private static final int[] ALONG_V = {32, 1024, 1024};

    private NodeSides() {
    }

    static int along(int direction) {
        return ALONG[direction >> 1];
    }

    static int alongU(int direction) {
        return ALONG_U[direction >> 1];
    }

    static int alongV(int direction) {
        return ALONG_V[direction >> 1];
    }

    /** The slice on the node's side in a direction. */
    static int border(int direction) {
        return (direction & 1) == 1 ? Node.SIZE - 1 : 0;
    }

    /** The first of a node's 32 layers of voxels that lies above the build height (32: none). */
    static int skyRow(int level, int nodeY, int buildHeight) {
        long blocks = (long) buildHeight - (long) nodeY * (Node.SIZE << level);
        return (int) Math.max(0, Math.min(Node.SIZE, blocks + (1 << level) - 1 >> level));
    }
}
