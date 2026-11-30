package com.rinkynooble.shaderscompanion.client;

import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * What the frame hook knows of this frame that Minecraft no longer keeps where the mod could read it: since 1.21.5 the
 * projection and the fog colour live in GPU buffers, so the hook copies them from the world render's arguments
 * (GameRendererMixin) before anything of the mod draws. Render thread only.
 */
public final class Frame {
    /** The world's projection this frame (view bobbing and nausea included), as {@code RenderSystem.getProjectionMatrix()} was. */
    private static final Matrix4f projection = new Matrix4f();
    /** The world's fog colour this frame (red, green, blue, alpha), as {@code RenderSystem.getShaderFogColor()} was. */
    private static final Vector4f fogColor = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F);

    private Frame() {
    }

    /** From the frame hook, before the mod's drawing. */
    public static void set(Matrix4f frameProjection, Vector4f frameFogColor) {
        projection.set(frameProjection);
        fogColor.set(frameFogColor);
    }

    /** A copy of this frame's projection. */
    public static Matrix4f projection() {
        return new Matrix4f(projection);
    }

    /** This frame's fog colour (red, green, blue). */
    public static float[] fogColor() {
        return new float[]{fogColor.x, fogColor.y, fogColor.z, fogColor.w};
    }
}
