package com.rinkynooble.shaderscompanion.client.far;

/**
 * Which nodes of which level the far terrain is drawn from, seen from a camera: an <b>octree cut</b>. A node of level L
 * (L at least 1) is split into its children while the camera is nearer to its box than {@code K * 2^L}; a node is drawn
 * when it isn't split and its parent is (or it is at the top level), within the far range and not entirely inside the
 * chunk terrain. That tiles space with no overlap and no gap, so the levels' seams line up. Distances are 3D, to the
 * nearest point of the node's box. The GPU picks the nodes by the same rule ({@code far_select.csh}, {@link #drawn}).
 * <p>
 * The nodes it may pick from must have their meshes by then: {@link #visit} gives those for which the rule holds with
 * every distance widened by a margin (half a node, at least 16 blocks) and the camera's slack, and those that may stay
 * because it holds within a whole node more, so that a small move back and forth changes nothing.
 */
final class FarRings {
    /**
     * How far past the chunk terrain's radius the selection draws the nodes' caves, in blocks (passed to
     * {@code far_select.csh}): the chunk terrain ends up to a chunk and a section's diagonal past it.
     */
    static final int CAVE_REACH = 40;
    /** Nodes get their caves this far before the selection draws them, so they are meshed by then. */
    private static final double CAVE_MARGIN = 24;
    /** The least margin of a node's distances, in blocks. */
    static final double LEAST_MARGIN = 16;

    /** Takes the nodes {@link #visit} finds. */
    @FunctionalInterface
    interface Visitor {
        /**
         * @param distance from the camera to the node's box
         * @param enters   a node not resident yet becomes so; false for one that only stays if it is
         * @param caves    the node needs its caves ({@link NodeMesh#caves}): it lies around the chunk terrain's edge
         */
        void node(long key, int level, double distance, boolean enters, boolean caves);
    }

    private FarRings() {
    }

    /** Whether a node is drawn at its level from exactly this camera, {@code far_select.csh}'s rule. */
    static boolean drawn(FarCamera c, int level, int x, int y, int z) {
        int top = c.topLevel();
        double distance = distance(c, level, x, y, z);
        return level <= top && (level == 0 || distance >= c.k() * (1 << level)) && distance < c.farRange() && !insideChunks(c, level, x, y, z)
                && (level == top || distance(c, level + 1, x >> 1, y >> 1, z >> 1) < c.k() * (2 << level));
    }

    /** The level the land at a place is drawn at from exactly this camera. */
    static int levelAt(FarCamera c, double x, double y, double z) {
        int level = c.topLevel();
        while (level > 0) {
            int size = Node.SIZE << level;
            if (distance(c, level, (int) Math.floor(x / size), (int) Math.floor(y / size), (int) Math.floor(z / size)) >= c.k() * (1 << level)) {
                return level;
            }
            level--;
        }
        return 0;
    }

    /** The distance from the camera to a node's box. */
    static double distance(FarCamera c, int level, int x, int y, int z) {
        int size = Node.SIZE << level;
        return FarCamera.distance(outside(c.x(), (double) x * size, size), outside(c.y(), (double) y * size, size), outside(c.z(), (double) z * size, size));
    }

    /** How far a coordinate lies outside a span. */
    private static double outside(double at, double from, double size) {
        return Math.max(0, Math.max(from - at, at - from - size));
    }

    /** Whether a node lies entirely inside the chunk terrain's cylinder. */
    private static boolean insideChunks(FarCamera c, int level, int x, int y, int z) {
        double size = Node.SIZE << level;
        double dx = Math.max(Math.abs(x * size - c.x()), Math.abs(x * size + size - c.x()));
        double dz = Math.max(Math.abs(z * size - c.z()), Math.abs(z * size + size - c.z()));
        double radius = c.chunkRadius();
        return dx * dx + dz * dz < radius * radius && y * size > c.y() - radius && y * size + size < c.y() + radius;
    }

    /** Finds the nodes that are to be resident for a camera in a level between these heights. */
    static void visit(FarCamera c, int minY, int maxY, Visitor visitor) {
        double far = c.farRange();
        int top = c.topLevel();
        // The chunk terrain's cylinder (none while its nodes are wanted too), narrower by the margin, since a node just inside
        // it shows as soon as the camera moves away, and by a chunk more for a node to leave
        double enterRadius = c.keepInside() ? 0 : Math.max(0, c.chunkRadius() - LEAST_MARGIN - c.slack());
        double leaveRadius = Math.max(0, enterRadius - 16);
        // The nodes with caves: from just inside the chunk terrain's radius to past what the selection draws
        double caveOuter = c.chunkRadius() + CAVE_REACH + CAVE_MARGIN + c.slack();
        double caveInner = Math.max(0, c.chunkRadius() - CAVE_MARGIN - c.slack());
        for (int level = 0; level <= top; level++) {
            int size = Node.SIZE << level;
            double enterMargin = Math.max(LEAST_MARGIN, size / 2.0) + c.slack();
            double stayMargin = enterMargin + size;
            // Split below this distance (the node's own level), and the parent below that one
            double split = level == 0 ? 0 : c.k() * (1 << level);
            double parentSplit = c.k() * (2 << level);
            double reach = level == top ? far + stayMargin : Math.min(far + stayMargin, parentSplit + stayMargin + 2.0 * size * Math.sqrt(3.0));
            double reach2 = reach * reach;
            int y0 = Math.floorDiv(minY, size);
            int y1 = Math.floorDiv(maxY - 1, size);
            int nx0 = (int) Math.floor((c.x() - reach) / size);
            int nx1 = (int) Math.floor((c.x() + reach) / size);
            int nz0 = (int) Math.floor((c.z() - reach) / size);
            int nz1 = (int) Math.floor((c.z() + reach) / size);
            for (int nz = nz0; nz <= nz1; nz++) {
                double bz = (double) nz * size;
                double dz = outside(c.z(), bz, size);
                double pdz = outside(c.z(), (double) (nz >> 1) * size * 2, size * 2);
                double fz = Math.max(Math.abs(c.z() - bz), Math.abs(c.z() - bz - size));
                for (int nx = nx0; nx <= nx1; nx++) {
                    double bx = (double) nx * size;
                    double dx = outside(c.x(), bx, size);
                    double horizontal2 = dx * dx + dz * dz;
                    if (horizontal2 > reach2) {
                        continue;
                    }
                    double pdx = outside(c.x(), (double) (nx >> 1) * size * 2, size * 2);
                    double fx = Math.max(Math.abs(c.x() - bx), Math.abs(c.x() - bx - size));
                    double far2 = fx * fx + fz * fz;
                    for (int ny = y0; ny <= y1; ny++) {
                        double by = (double) ny * size;
                        double dy = outside(c.y(), by, size);
                        double distance = Math.sqrt(horizontal2 + dy * dy);
                        double parentDistance = level == top ? 0 : FarCamera.distance(pdx, outside(c.y(), (double) (ny >> 1) * size * 2, size * 2), pdz);
                        // Its box's most distant height from the camera, for the cylinders' height
                        double fy = Math.max(Math.abs(c.y() - by), Math.abs(c.y() - by - size));
                        if (!within(level, top, distance, parentDistance, split, parentSplit, far, stayMargin) || inside(far2, fy, leaveRadius)) {
                            continue;
                        }
                        boolean enters = within(level, top, distance, parentDistance, split, parentSplit, far, enterMargin) && !inside(far2, fy, enterRadius);
                        boolean caves = horizontal2 < caveOuter * caveOuter && dy < caveOuter && !inside(far2, fy, caveInner);
                        visitor.node(Node.key(level, nx, ny, nz), level, distance, enters, caves);
                    }
                }
            }
        }
    }

    /** The cut's rule with every distance widened by a margin. */
    private static boolean within(int level, int top, double distance, double parentDistance, double split, double parentSplit, double far, double margin) {
        return (level == top || parentDistance < parentSplit + margin) && (level == 0 || distance >= split - margin) && distance < far + margin;
    }

    /** Whether a box, by the square of its most distant corner's horizontal distance and its most distant height, lies inside a cylinder around the camera. */
    private static boolean inside(double far2, double fy, double radius) {
        return far2 < radius * radius && fy < radius;
    }
}
