package com.rinkynooble.shaderscompanion.client.view;

import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.mixin.EntityRenderDispatcherAccessor;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;

/**
 * How entities and block entities are drawn into the views' capture: the part of {@link EntityCapture} that follows
 * Minecraft's entity rendering, in the words of Minecraft 1.20.1 to 1.21.1, whose renderers draw straight into the buffer
 * source they are given. Between {@link #begin} and {@link #close} the capture also stands in for the main buffer source
 * ({@link CaptureBufferSource}), and no shadows are drawn. Render thread only.
 */
final class EntityDraw implements AutoCloseable {
    private final EntityRenderDispatcher entities;
    private final BlockEntityRenderDispatcher blockEntities;
    private final MultiBufferSource buffers;
    private final CaptureBufferSource.Redirect redirect;
    private final boolean shadows;
    private PoseStack poseStack = new PoseStack();

    private EntityDraw(Minecraft mc, EntityCapture capture) {
        this.entities = mc.getEntityRenderDispatcher();
        this.blockEntities = mc.getBlockEntityRenderDispatcher();
        this.buffers = capture::sink;
        this.shadows = ((EntityRenderDispatcherAccessor) this.entities).shaderscompanion$shouldRenderShadow();
        this.redirect = CaptureBufferSource.redirect(capture);
        this.entities.setRenderShadow(false);
    }

    /** Whether the game's renderers are set up for drawing entities (the world has been drawn once since it loaded). */
    static boolean ready(Minecraft mc) {
        return mc.getEntityRenderDispatcher().camera != null && mc.getBlockEntityRenderDispatcher().camera != null;
    }

    /** The box an entity is culled by. */
    static AABB cullingBox(Entity entity) {
        return entity.getBoundingBoxForCulling();
    }

    /** A new collection starts. */
    static void nextCollection() {
    }

    /** Draws into the capture from here on, as seen from this camera. */
    static EntityDraw begin(Minecraft mc, EntityCapture capture, Camera camera, float partialTick) {
        return new EntityDraw(mc, capture);
    }

    /** Draws an entity at x, y, z relative to the camera, in this light. */
    void entity(Entity entity, float partialTick, double x, double y, double z, int light) {
        float yaw = Mth.lerp(partialTick, entity.yRotO, entity.getYRot());
        try {
            this.entities.render(entity, x, y, z, yaw, partialTick, this.poseStack, this.buffers, light);
        } catch (Throwable t) {
            // Left half way in: the next one starts with a clean one
            this.poseStack = new PoseStack();
            throw t;
        }
    }

    /** Draws a block entity with its block's corner at x, y, z relative to the camera. */
    void blockEntity(BlockEntity blockEntity, float partialTick, double x, double y, double z) {
        try {
            this.poseStack.pushPose();
            this.poseStack.translate(x, y, z);
            this.blockEntities.render(blockEntity, partialTick, this.poseStack, this.buffers);
            this.poseStack.popPose();
        } catch (Throwable t) {
            this.poseStack = new PoseStack();
            throw t;
        }
    }

    @Override
    public void close() {
        this.entities.setRenderShadow(this.shadows);
        this.redirect.close();
    }
}
