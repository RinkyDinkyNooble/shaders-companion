package com.rinkynooble.shaderscompanion.client.far;

/**
 * Something drawn into the far terrain's opaque layer after its own opaque surfaces, with the same outputs (API.md, "Far
 * terrain": albedo, data, the far depth) and depth buffer, so that hills hide it and the shader pack shades it with them.
 * The layer is bound; the guest may change the program, the vertex array and its buffers, the texture on unit 0, culling
 * and the depth function. Render thread.
 */
@FunctionalInterface
public interface LayerGuest {
    /**
     * How the layer is drawn this frame.
     *
     * @param viewProjection for positions relative to the camera, column by column: reverse Z with an infinite far plane, or
     *                       with {@code logDepth} any
     * @param viewZ          the view matrix's z row: the protocol's depth is of this z
     * @param jitterX        added to clip-space x (times w), like y
     * @param near           the hardware depth's near plane
     * @param logDepth       0, or 1 / log2(far / near) where the fragment shader writes a logarithmic depth
     * @param depthA         the protocol's depth: 0.5 + 0.5 (A - B / distance along the view)
     * @param depthB         as above
     * @param depthNear      nearer than this the protocol's depth is 0
     * @param cameraX        the camera, like y and z
     * @param k              level L of the far terrain is drawn from about {@code k * 2^L} blocks on: its voxels are 2^L blocks
     * @param voxels         the size of the voxels at a place
     * @param chunkRadius    inside this radius, across and up, the pack shows the chunk terrain where it has drawn anything
     * @param pixels         how many pixels something a block high, a block away, covers
     */
    record Layers(float[] viewProjection, float[] viewZ, float jitterX, float jitterY, float near, float logDepth, float depthA, float depthB, float depthNear,
                  double cameraX, double cameraY, double cameraZ, float k, Voxels voxels, float chunkRadius, float pixels) {
    }

    /** How large the far terrain's voxels are, in blocks, where it draws a place. */
    @FunctionalInterface
    interface Voxels {
        int at(double x, double y, double z);
    }

    void draw(Layers layers);
}
