package com.rinkynooble.shaderscompanion.client.game;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.rinkynooble.shaderscompanion.compat.LevelCalls;
import java.io.File;
import java.io.IOException;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;

/** What the shared code asks of the client: its camera, clock, chat and pictures, in the words of Minecraft 1.20.1 to 1.21.1. */
public final class ClientCalls {
    private ClientCalls() {
    }

    /** The dimensions the world the player is in has, as the server names them. */
    public static Set<String> dimensions() {
        return Minecraft.getInstance().getConnection().levels().stream().map(LevelCalls::id).collect(Collectors.toSet());
    }

    /** The time of day from 0 to 1: 0 noon, 0.25 sunset, 0.5 midnight, 0.75 sunrise. */
    public static float timeOfDay(ClientLevel level, float partialTick) {
        return level.getTimeOfDay(partialTick);
    }

    // The camera

    public static Camera camera() {
        return Minecraft.getInstance().gameRenderer.getMainCamera();
    }

    public static Vec3 position(Camera camera) {
        return camera.getPosition();
    }

    public static BlockPos block(Camera camera) {
        return camera.getBlockPosition();
    }

    /** Whom the camera looks through or after. */
    public static Entity entity(Camera camera) {
        return camera.getEntity();
    }

    /** Which way it looks, in degrees, as Minecraft's yaw. */
    public static float yaw(Camera camera) {
        return camera.getYRot();
    }

    /** How far down it looks, in degrees, as Minecraft's pitch. */
    public static float pitch(Camera camera) {
        return camera.getXRot();
    }

    /** The way to its left. */
    public static Vector3fc left(Camera camera) {
        return camera.getLeftVector();
    }

    /** The way that is up on the screen. */
    public static Vector3fc up(Camera camera) {
        return camera.getUpVector();
    }

    /** The way it looks. */
    public static Vector3fc look(Camera camera) {
        return camera.getLookVector();
    }

    // The chat

    /** Writes a line into the player's own chat. */
    public static void chat(Component line) {
        Minecraft.getInstance().gui.getChat().addMessage(line);
    }

    /** A style for a text that runs a command when clicked and shows it when pointed at. */
    public static Style runs(Style style, String command) {
        return style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command)));
    }

    // Liquids

    /** Whether a liquid is drawn in the translucent layer. */
    public static boolean isTranslucent(FluidState fluid) {
        return ItemBlockRenderTypes.getRenderLayer(fluid) == RenderType.translucent();
    }

    // Pictures

    /** Writes a picture of ABGR pixels, row after row, as PNG. */
    public static void savePicture(int[] pixels, int width, File file) throws IOException {
        try (NativeImage image = new NativeImage(width, pixels.length / width, false)) {
            for (int i = 0; i < pixels.length; i++) {
                image.setPixelRGBA(i % width, i / width, pixels[i]);
            }
            image.writeToFile(file);
        }
    }

    // What is drawn

    /** The render target the world is drawn into. */
    public static RenderTarget screen() {
        return Minecraft.getInstance().getMainRenderTarget();
    }

    /** Has the chunk renderer build a section (a chunk cube's coordinates) again. */
    public static void rebuildSection(int x, int y, int z) {
        Minecraft.getInstance().levelRenderer.setSectionDirty(x, y, z);
    }

    /** Has the chunk renderer build the whole terrain again. */
    public static void rebuildTerrain() {
        Minecraft.getInstance().levelRenderer.allChanged();
    }

    /** Whether a boss makes the world foggy. */
    public static boolean bossFog() {
        return Minecraft.getInstance().gui.getBossOverlay().shouldCreateWorldFog();
    }
}
