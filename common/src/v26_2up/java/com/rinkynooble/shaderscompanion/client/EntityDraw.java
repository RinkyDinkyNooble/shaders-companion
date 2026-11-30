package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;

/**
 * How one entity or block entity is drawn into the views' capture on Minecraft 26.2 and 26.3 (one file for both): the part of
 * {@link EntityCapture} that follows Minecraft's entity rendering. The renderer extracts a render state from the entity
 * and submits its models, items, flames and the rest to a collector; since 26.2 a feature dispatcher then prepares the
 * submitted features into a staged GPU vertex buffer and draws them with render passes. The capture has a collector
 * and a dispatcher of its own and prepares the features after each entity while {@link CaptureBufferSource} hands the
 * feature renderers the capture's sinks (CaptureBuffersMixin), so the vertices of one entity arrive within its own call
 * (which keeps the per-entity rollback after a failure and the entity LOD's kept vertices working). The prepared frame
 * is closed without drawing it: its staged buffer got nothing. Render thread only.
 */
final class EntityDraw {
    private static EntityDraw instance;

    private final SubmitNodeStorage storage = new SubmitNodeStorage();
    private final FeatureRenderDispatcher features;
    private final CameraRenderState camera = new CameraRenderState();

    private EntityDraw(Minecraft mc) {
        this.features = new FeatureRenderDispatcher(mc.gameRenderer.renderBuffers(), mc.getModelManager(), mc.getAtlasManager(), mc.font,
                mc.gameRenderer.gameRenderState());
    }

    /** The one instance (made on first use: it needs the game's renderers). */
    static EntityDraw get() {
        if (instance == null) {
            instance = new EntityDraw(Minecraft.getInstance());
        }
        return instance;
    }

    /** Whether the game's renderers are set up for drawing entities (the world has been drawn once since it loaded). */
    static boolean ready(Minecraft mc) {
        return mc.getEntityRenderDispatcher().camera != null;
    }

    /** The box an entity's renderer culls it by (1.21.1 asked the entity; 1.21.2 moved it to the renderer). */
    static AABB cullingBox(EntityRenderDispatcher dispatcher, Entity entity) {
        return ((com.rinkynooble.shaderscompanion.mixin.EntityRendererInvoker) dispatcher.getRenderer(entity)).shaderscompanion$boundingBoxForCulling(entity);
    }

    /** The camera the submitted features face (name tags, flames, billboards): the view's own, as the frame sees it. */
    void setCamera(Camera view, float partialTick) {
        this.camera.initialized = view.isInitialized();
        this.camera.pos = view.position();
        this.camera.blockPos = view.blockPosition();
        this.camera.xRot = view.xRot();
        this.camera.yRot = view.yRot();
        this.camera.orientation.set(view.rotation());
    }

    /**
     * Draws an entity at x, y, z relative to the view's origin into the capture's sinks. Its shadow, outline, name tag
     * and leashes are left out (the views draw none of them, and the capture drops their render types anyway).
     */
    void entity(EntityRenderDispatcher dispatcher, Entity entity, float partialTick, double x, double y, double z) {
        try {
            EntityRenderState state = dispatcher.extractEntity(entity, partialTick);
            state.outlineColor = EntityRenderState.NO_OUTLINE;
            state.shadowPieces.clear();
            state.shadowRadius = 0.0F;
            state.nameTag = null;
            state.leashStates = null;
            dispatcher.submit(state, this.camera, x, y, z, new PoseStack(), this.storage);
        } finally {
            this.prepareSubmitted();
        }
    }

    /** Draws a block entity with its block's corner at x, y, z relative to the view's origin; false when it has nothing to draw. */
    boolean blockEntity(BlockEntityRenderDispatcher dispatcher, BlockEntity blockEntity, float partialTick, double x, double y, double z) {
        try {
            // Since 26.2 the extraction is asked for the culled or the global block entities of a section (a renderer
            // drawing off screen is global); the capture's candidates are both
            BlockEntityRenderState state = dispatcher.tryExtractRenderState(blockEntity, partialTick, null, false);
            if (state == null) {
                state = dispatcher.tryExtractRenderState(blockEntity, partialTick, null, true);
            }
            if (state == null) {
                return false;
            }
            PoseStack poseStack = new PoseStack();
            poseStack.translate(x, y, z);
            dispatcher.submit(state, poseStack, this.storage, this.camera);
            return true;
        } finally {
            this.prepareSubmitted();
        }
    }

    /**
     * Prepares what was submitted, which empties the collector: the feature renderers write the vertices into the
     * capture's sinks while they prepare, and the frame is closed without being drawn.
     */
    private void prepareSubmitted() {
        try (FeatureRenderDispatcher.PreparedFrame frame = this.features.prepareFrame(this.storage)) {
            // Nothing to draw: the vertices went to the capture
        }
    }

    /** At the start of a collection (the collector of 26.2 keeps no render types between frames). */
    void endFrame() {
    }
}
