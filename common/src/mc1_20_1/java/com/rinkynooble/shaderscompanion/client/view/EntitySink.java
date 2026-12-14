package com.rinkynooble.shaderscompanion.client.view;

import com.mojang.blaze3d.vertex.VertexConsumer;

/**
 * Takes the vertices a renderer writes for one render type, in the words of Minecraft 1.20.1's vertex consumers (each
 * vertex ends with {@link #endVertex}), and keeps them in the views' layout ({@link EntityVertices}). A vertex takes the
 * capture's current light and id where the renderer gives none.
 */
final class EntitySink implements VertexConsumer {
    final EntityVertices out;
    private final EntityCapture capture;
    private float x;
    private float y;
    private float z;
    private float u;
    private float v;
    private int color = -1;
    private int overlay;
    private int light;
    private float nx;
    private float ny = 1.0F;
    private float nz;
    private boolean defaultColorSet;
    private int defaultColor = -1;

    EntitySink(EntityVertices out, EntityCapture capture) {
        this.out = out;
        this.capture = capture;
    }

    /** Writes a vertex that was started: here each is written as it ends. */
    void finish() {
    }

    /** Forgets a vertex that was started and not written (a failed entity's). */
    void drop() {
        this.color = this.defaultColorSet ? this.defaultColor : -1;
    }

    @Override
    public VertexConsumer vertex(double x, double y, double z) {
        this.x = (float) x;
        this.y = (float) y;
        this.z = (float) z;
        return this;
    }

    @Override
    public VertexConsumer color(int r, int g, int b, int a) {
        this.color = rgba(r, g, b, a);
        return this;
    }

    @Override
    public VertexConsumer uv(float u, float v) {
        this.u = u;
        this.v = v;
        return this;
    }

    @Override
    public VertexConsumer overlayCoords(int u, int v) {
        this.overlay = EntityVertices.overlayCode(u, v);
        return this;
    }

    @Override
    public VertexConsumer uv2(int u, int v) {
        this.light = (u & 0xFFFF) | (v & 0xFFFF) << 16;
        return this;
    }

    @Override
    public VertexConsumer normal(float x, float y, float z) {
        this.nx = x;
        this.ny = y;
        this.nz = z;
        return this;
    }

    @Override
    public void endVertex() {
        this.out.add(this.x, this.y, this.z, this.color, this.u, this.v, this.overlay, this.light, this.nx, this.ny, this.nz, this.capture.id());
        this.color = this.defaultColorSet ? this.defaultColor : -1;
        this.light = this.capture.light();
        this.overlay = 0;
    }

    @Override
    public void defaultColor(int r, int g, int b, int a) {
        this.defaultColorSet = true;
        this.defaultColor = rgba(r, g, b, a);
        this.color = this.defaultColor;
    }

    @Override
    public void unsetDefaultColor() {
        this.defaultColorSet = false;
        this.defaultColor = -1;
    }

    private static int rgba(int r, int g, int b, int a) {
        return (r & 255) | (g & 255) << 8 | (b & 255) << 16 | (a & 255) << 24;
    }
}
