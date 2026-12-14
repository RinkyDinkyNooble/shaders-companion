package com.rinkynooble.shaderscompanion.client.game;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;

/**
 * What the frame hook knows of this frame that Minecraft no longer keeps where the mod could read it: since 1.21.5 the
 * projection and the fog colour live in GPU buffers, so the hook copies them from the world render's arguments
 * (GameRendererMixin) before anything of the mod draws. Also the sun and the daylight the far terrain's debug view is
 * lit by, which 1.21.11 keeps as environment attributes. Render thread only.
 */
public final class Frame {
    /** The sky light factor at night (Minecraft's Timelines.NIGHT_SKY_LIGHT_FACTOR); 1 at noon. */
    private static final float NIGHT_SKY_LIGHT = 0.24F;

    /** The world's projection this frame (view bobbing and nausea included), as {@code RenderSystem.getProjectionMatrix()} was. */
    private static final Matrix4f projection = new Matrix4f();
    /** The world's fog colour this frame (red, green, blue, alpha), as {@code RenderSystem.getShaderFogColor()} was. */
    private static final Vector4f fogColor = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F);

    private Frame() {
    }

    /** From the frame hook, before the mod's drawing. */
    public static void set(Matrix4fc frameProjection, Vector4fc frameFogColor) {
        projection.set(frameProjection);
        fogColor.set(frameFogColor);
    }

    /** A copy of this frame's projection. */
    public static Matrix4f projection() {
        return new Matrix4f(projection);
    }

    /**
     * The sun's angle in radians, 0 at noon (as 1.21.1's level sun angle was): 1.21.11's sun angle is an environment
     * attribute in degrees, the same angle.
     */
    public static float sunAngle() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return 0.0F;
        }
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        return Mc.camera().attributeProbe().getValue(EnvironmentAttributes.SUN_ANGLE, partial) * Mth.DEG_TO_RAD;
    }

    /**
     * Daylight from 0 at night to 1 at noon, dimmed by rain and thunder: the sky light factor goes from 0.24 at night to 1,
     * which maps onto 1.21.1's sky darkening, (darken - 0.2) / 0.8, exactly, weather included.
     */
    public static float daylight() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return 1.0F;
        }
        float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        float factor = Mc.camera().attributeProbe().getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, partial);
        return Mth.clamp((factor - NIGHT_SKY_LIGHT) / (1.0F - NIGHT_SKY_LIGHT), 0.0F, 1.0F);
    }

    /** This frame's fog colour (red, green, blue, alpha). */
    public static float[] fogColor() {
        return new float[]{fogColor.x, fogColor.y, fogColor.z, fogColor.w};
    }
}
