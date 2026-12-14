package com.rinkynooble.shaderscompanion.client.view;

import com.mojang.blaze3d.vertex.VertexConsumer;

/**
 * Takes the vertices a renderer writes for one render type, in the words of Minecraft 1.21 and later's vertex consumers,
 * and keeps them in the views' layout ({@link EntityVertices}). A vertex starts with {@link #addVertex} and takes the values
 * set after it (white, the capture's current light and id where the renderer gives none; the normal carries over); nothing
 * says where it ends, so it is written when the next one starts or when the sink is read ({@link #finish}).
 * <p>
 * The methods without @Override are in VertexConsumer only since 1.21.11 (setLineWidth) or 26.3 (setUv3).
 */
final class EntitySink implements VertexConsumer {
    final EntityVertices out;
    private final EntityCapture capture;
    /** A vertex has been started and not yet written. */
    private boolean pending;
    private float x;
    private float y;
    private float z;
    private float u;
    private float v;
    private int color = -1;
    private int overlay;
    private int light;
    private int id;
    private float nx;
    private float ny = 1.0F;
    private float nz;

    EntitySink(EntityVertices out, EntityCapture capture) {
        this.out = out;
        this.capture = capture;
    }

    /** Writes the vertex that was started last, if it isn't yet. */
    void finish() {
        if (this.pending) {
            this.pending = false;
            this.out.add(this.x, this.y, this.z, this.color, this.u, this.v, this.overlay, this.light, this.nx, this.ny, this.nz, this.id);
        }
    }

    /** Forgets a vertex that was started and not written (a failed entity's). */
    void drop() {
        this.pending = false;
    }

    @Override
    public VertexConsumer addVertex(float x, float y, float z) {
        this.finish();
        this.pending = true;
        this.color = -1;
        this.overlay = 0;
        this.light = this.capture.light();
        this.id = this.capture.id();
        this.x = x;
        this.y = y;
        this.z = z;
        return this;
    }

    @Override
    public VertexConsumer setColor(int r, int g, int b, int a) {
        this.color = (r & 255) | (g & 255) << 8 | (b & 255) << 16 | (a & 255) << 24;
        return this;
    }

    @Override
    public VertexConsumer setColor(int argb) {
        return this.setColor(argb >> 16, argb >> 8, argb, argb >>> 24);
    }

    @Override
    public VertexConsumer setUv(float u, float v) {
        this.u = u;
        this.v = v;
        return this;
    }

    @Override
    public VertexConsumer setUv1(int u, int v) {
        this.overlay = EntityVertices.overlayCode(u, v);
        return this;
    }

    @Override
    public VertexConsumer setUv2(int u, int v) {
        this.light = (u & 0xFFFF) | (v & 0xFFFF) << 16;
        return this;
    }

    /** The inline glint's texture coordinate: the views draw no glint. */
    public VertexConsumer setUv3(float u, float v) {
        return this;
    }

    @Override
    public VertexConsumer setNormal(float x, float y, float z) {
        this.nx = x;
        this.ny = y;
        this.nz = z;
        return this;
    }

    public VertexConsumer setLineWidth(float width) {
        return this;
    }
}
