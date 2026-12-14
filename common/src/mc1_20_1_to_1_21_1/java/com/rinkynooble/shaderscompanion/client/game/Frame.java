package com.rinkynooble.shaderscompanion.client.game;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/**
 * This frame's projection, fog colour, sun and daylight, in the words of Minecraft 1.20.1 to 1.21.1 (RenderSystem holds the
 * first two). The frame hook says how far the frame is into its tick. Render thread only.
 */
public final class Frame {
    private static float partialTick;

    private Frame() {
    }

    /** From the frame hook, before the mod's drawing. */
    public static void set(float framePartialTick) {
        partialTick = framePartialTick;
    }

    /** A copy of this frame's projection (view bobbing and nausea included). */
    public static Matrix4f projection() {
        return new Matrix4f(RenderSystem.getProjectionMatrix());
    }

    /** The sun's angle in radians, 0 at noon. */
    public static float sunAngle() {
        ClientLevel level = Minecraft.getInstance().level;
        return level == null ? 0.0F : level.getSunAngle(partialTick);
    }

    /** Daylight from 0 at night to 1 at noon, dimmed by rain and thunder. */
    public static float daylight() {
        ClientLevel level = Minecraft.getInstance().level;
        return level == null ? 1.0F : Mth.clamp((level.getSkyDarken(partialTick) - 0.2F) / 0.8F, 0.0F, 1.0F);
    }

    /** This frame's fog colour (red, green, blue, alpha). */
    public static float[] fogColor() {
        return RenderSystem.getShaderFogColor().clone();
    }
}
