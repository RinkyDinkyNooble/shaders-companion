package com.rinkynooble.shaderscompanion.client.game;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * The parts of Minecraft that 26.2 renamed or moved, as they are in 26.3 (the GPU device and the primitive topology in
 * com.mojang.renderpearl): the main render target and camera are the game renderer's, the chat and boss overlay the
 * HUD's, the section updates the level extractor's, and the backend has a name of its own (OpenGL or Vulkan). The shared
 * code asks here.
 */
public final class Mc {
    private Mc() {
    }

    public static RenderTarget mainRenderTarget() {
        return Minecraft.getInstance().gameRenderer.mainRenderTarget();
    }

    public static Camera camera() {
        return Minecraft.getInstance().gameRenderer.mainCamera();
    }

    /** A line in the chat from the client itself. */
    public static void chat(Component message) {
        Minecraft.getInstance().gui.hud.getChat().addClientSystemMessage(message);
    }

    /** Whether a boss makes the world foggy. */
    public static boolean bossFog() {
        return Minecraft.getInstance().gui.hud.getBossOverlay().shouldCreateWorldFog();
    }

    /** Has the chunk renderer build a section again. */
    public static void setSectionDirty(int x, int y, int z) {
        Minecraft.getInstance().levelExtractor.setSectionDirty(x, y, z);
    }

    /** Has the chunk renderer build every section again. */
    public static void allChanged() {
        Minecraft.getInstance().levelExtractor.allChanged();
    }

    /**
     * Whether a render type draws triangles or quads with the entities' vertex layout or the blocks'. Since 26.3 enchanted
     * items draw their model and glint in one render type, the "special" ones with the entity layout plus the glint's texture
     * coordinate (which the capture ignores).
     */
    public static boolean entityLayout(RenderType type) {
        return (type.format() == DefaultVertexFormat.ENTITY || type.format() == DefaultVertexFormat.BLOCK || type.format() == DefaultVertexFormat.ENTITY_GLINT_SPECIAL)
                && (type.primitiveTopology() == PrimitiveTopology.QUADS || triangles(type));
    }

    public static boolean triangles(RenderType type) {
        return type.primitiveTopology() == PrimitiveTopology.TRIANGLES;
    }

    /** The box an entity's renderer culls it by (since 26.3 at the frame's partial tick). */
    public static net.minecraft.world.phys.AABB cullingBox(net.minecraft.client.renderer.entity.EntityRenderer<?, ?> renderer, net.minecraft.world.entity.Entity entity) {
        return ((com.rinkynooble.shaderscompanion.mixin.EntityRendererInvoker) renderer).shaderscompanion$boundingBoxForCulling(entity,
                Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true));
    }

    /** The graphics backend the game runs on ("OpenGL" or "Vulkan"), or null before the device exists. */
    public static @Nullable String backendName() {
        GpuDevice device = RenderSystem.tryGetDevice();
        return device == null ? null : device.getDeviceInfo().backendName();
    }
}
