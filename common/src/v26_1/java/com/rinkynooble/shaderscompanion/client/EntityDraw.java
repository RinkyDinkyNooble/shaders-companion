package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;

/**
 * How one entity or block entity is drawn into the views' capture on Minecraft 26.1: the part of {@link EntityCapture}
 * that follows Minecraft's entity rendering, which since 1.21.9 runs in three steps. The renderer extracts a render
 * state from the entity, submits that state's models, items, flames and the rest to a collector, and a feature
 * dispatcher draws what was submitted into a buffer source. The capture has a collector and a dispatcher of its own,
 * whose buffer source is {@link CaptureBufferSource} (so the capture's sinks get the vertices), and draws the submitted
 * features after each entity: the vertices of one entity then arrive within its own call, which keeps the per-entity
 * rollback after a failure and the entity LOD's kept vertices working as before. Render thread only.
 */
final class EntityDraw {
    private static EntityDraw instance;

    private final SubmitNodeStorage storage = new SubmitNodeStorage();
    private final FeatureRenderDispatcher features;
    private final CameraRenderState camera = new CameraRenderState();

    private EntityDraw(Minecraft mc) {
        CaptureBufferSource buffers = CaptureBufferSource.instance();
        this.features = new FeatureRenderDispatcher(this.storage, mc.getModelManager(), buffers, mc.getAtlasManager(),
                mc.renderBuffers().outlineBufferSource(), buffers, mc.font, mc.gameRenderer.getGameRenderState());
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

    /** Whether a render type draws entity-layout quads, the only geometry the capture keeps. */
    static boolean entityQuads(RenderType type) {
        return type.format() == DefaultVertexFormat.ENTITY && type.mode() == VertexFormat.Mode.QUADS;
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
            this.features.renderAllFeatures();
        } finally {
            this.storage.clear();
        }
    }

    /** Draws a block entity with its block's corner at x, y, z relative to the view's origin; false when it has nothing to draw. */
    boolean blockEntity(BlockEntityRenderDispatcher dispatcher, BlockEntity blockEntity, float partialTick, double x, double y, double z) {
        try {
            BlockEntityRenderState state = dispatcher.tryExtractRenderState(blockEntity, partialTick, null);
            if (state == null) {
                return false;
            }
            PoseStack poseStack = new PoseStack();
            poseStack.translate(x, y, z);
            dispatcher.submit(state, poseStack, this.storage, this.camera);
            this.features.renderAllFeatures();
            return true;
        } finally {
            this.storage.clear();
        }
    }

    /** At the start of a collection: lets the collector forget the render types it no longer sees. */
    void endFrame() {
        this.storage.endFrame();
    }
}
