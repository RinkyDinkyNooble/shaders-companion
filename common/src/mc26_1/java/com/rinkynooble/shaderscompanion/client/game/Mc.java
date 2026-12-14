package com.rinkynooble.shaderscompanion.client.game;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * The parts of Minecraft 26.1 that 26.2 renamed or moved (the main render target and camera went to the game renderer,
 * the chat and boss overlay to the HUD, the section updates to the level extractor, and the primitive mode became a
 * topology): the shared code asks here.
 */
public final class Mc {
    private Mc() {
    }

    public static RenderTarget mainRenderTarget() {
        return Minecraft.getInstance().getMainRenderTarget();
    }

    public static Camera camera() {
        return Minecraft.getInstance().gameRenderer.getMainCamera();
    }

    /** A line in the chat from the client itself. */
    public static void chat(Component message) {
        Minecraft.getInstance().gui.getChat().addClientSystemMessage(message);
    }

    /** Whether a boss makes the world foggy. */
    public static boolean bossFog() {
        return Minecraft.getInstance().gui.getBossOverlay().shouldCreateWorldFog();
    }

    /** Has the chunk renderer build a section again. */
    public static void setSectionDirty(int x, int y, int z) {
        Minecraft.getInstance().levelRenderer.setSectionDirty(x, y, z);
    }

    /** Has the chunk renderer build every section again. */
    public static void allChanged() {
        Minecraft.getInstance().levelRenderer.allChanged();
    }

    /** Whether a render type draws triangles or quads with the entities' vertex layout or the blocks'. */
    public static boolean entityLayout(RenderType type) {
        return (type.format() == DefaultVertexFormat.ENTITY || type.format() == DefaultVertexFormat.BLOCK)
                && (type.mode() == VertexFormat.Mode.QUADS || triangles(type));
    }

    public static boolean triangles(RenderType type) {
        return type.mode() == VertexFormat.Mode.TRIANGLES;
    }

    /** The box an entity's renderer culls it by (since 26.3 at the frame's partial tick). */
    public static net.minecraft.world.phys.AABB cullingBox(net.minecraft.client.renderer.entity.EntityRenderer<?, ?> renderer, net.minecraft.world.entity.Entity entity) {
        return ((com.rinkynooble.shaderscompanion.mixin.EntityRendererInvoker) renderer).shaderscompanion$boundingBoxForCulling(entity);
    }

    /** The graphics backend the game runs on ("OpenGL"; 26.1 has no other), or null before the device exists. */
    public static @Nullable String backendName() {
        GpuDevice device = RenderSystem.tryGetDevice();
        return device == null ? null : device.getBackendName();
    }
}
