package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.client.gl.Program;

/**
 * Where the far terrain is seen from and the settings its levels come from: a frame's camera for the GPU's selection,
 * or one for the resident set, which is worked out for every place within {@link #slack} of it.
 * <p>
 * With H the window height, FOV the vertical field of view and P the pixels a voxel may cover
 * ({@code farPixelsPerVoxel}), level L is fine enough from {@code K * 2^L} blocks out, {@code K = (H / 2) / tan(FOV / 2) / P}
 * (252 at 1009 pixels, FOV 90, P 2).
 *
 * @param k              K, in blocks
 * @param farRange       how far the far terrain reaches, in blocks
 * @param renderDistance the chunk terrain's, in chunks
 * @param keepInside     the nodes inside the chunk terrain stay resident too (the far shadow map's casters)
 * @param slack          the places this camera stands for lie within this many blocks of it
 * @param room           the geometry the GPU has room for, in {@link GeometryRuns} units
 */
record FarCamera(double x, double y, double z, double k, int farRange, int renderDistance, boolean keepInside, double slack, long room) {
    static double k(int windowHeight, double fovDegrees, int pixelsPerVoxel) {
        return windowHeight / 2.0 / Math.tan(Math.toRadians(fovDegrees) / 2.0) / pixelsPerVoxel;
    }

    /** Whether the levels come from the same settings (the camera may have moved, and the GPU's room changed). */
    boolean sameRings(FarCamera o) {
        return o != null && k == o.k && farRange == o.farRange && renderDistance == o.renderDistance && keepInside == o.keepInside;
    }

    double distance(FarCamera o) {
        return distance(x - o.x, y - o.y, z - o.z);
    }

    static double distance(double dx, double dy, double dz) {
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** The camera's place for a far program: its block and the rest, so that positions far from the origin keep their precision. */
    void set(Program program) {
        int blockX = (int) Math.floor(x);
        int blockY = (int) Math.floor(y);
        int blockZ = (int) Math.floor(z);
        program.set("u_CameraBlock", blockX, blockY, blockZ);
        program.set("u_CameraFrac", (float) (x - blockX), (float) (y - blockY), (float) (z - blockZ));
    }

    /** The coarsest level drawn: the last whose inner edge (K * 2^L) is within the far range. */
    int topLevel() {
        int top = 0;
        while (top + 1 < Node.LEVELS && k * (2 << top) < farRange) {
            top++;
        }
        return top;
    }

    /**
     * The chunk terrain the far terrain leaves out: Embeddium draws the sections whose nearest point is within the render
     * distance of the camera, horizontally (a cylinder) and vertically (RenderSectionDistanceFilter.DEFAULT, with
     * shaders on); the outermost ring of loaded chunks isn't built, so one chunk less.
     */
    float chunkRadius() {
        return Math.max(0, renderDistance - 1) * 16.0F;
    }
}
