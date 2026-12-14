package com.rinkynooble.shaderscompanion.client.view;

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
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import org.joml.Quaternionf;

/**
 * How one entity or block entity is drawn into the views' capture: the part of {@link EntityCapture} that follows
 * Minecraft's entity rendering, which since 1.21.9 runs in three steps. The renderer extracts a render state from the
 * entity, submits that state's models, items, flames and the rest to a collector, and a feature dispatcher draws what was
 * submitted into a buffer source. The capture has a collector and a dispatcher of its own, whose buffer source is
 * {@link CaptureBufferSource} (so the capture's sinks get the vertices), and draws the submitted features after each
 * entity: the vertices of one entity then arrive within its own call, which keeps the per-entity rollback after a
 * failure and the entity LOD's kept vertices working as before. Render thread only.
 */
final class EntityDraw implements AutoCloseable {
    private static EntityDraw instance;

    private final SubmitNodeStorage storage = new SubmitNodeStorage();
    private final FeatureRenderDispatcher features;
    private final CameraRenderState camera = new CameraRenderState();
    private CaptureBufferSource.Redirect redirect;

    private EntityDraw(Minecraft mc) {
        CaptureBufferSource buffers = CaptureBufferSource.instance();
        this.features = new FeatureRenderDispatcher(this.storage, mc.getBlockRenderer(), buffers, mc.getAtlasManager(),
                mc.renderBuffers().outlineBufferSource(), buffers, mc.font);
    }

    /** Draws into the capture from here on, as seen from this camera. (One instance, made on first use: it needs the game's renderers.) */
    static EntityDraw begin(Minecraft mc, EntityCapture capture, Camera camera, float partialTick) {
        if (instance == null) {
            instance = new EntityDraw(mc);
        }
        instance.setCamera(camera, partialTick);
        instance.redirect = CaptureBufferSource.redirect(capture);
        return instance;
    }

    @Override
    public void close() {
        this.redirect.close();
    }

    /** Whether the game's renderers are set up for drawing entities (the world has been drawn once since it loaded). */
    static boolean ready(Minecraft mc) {
        return mc.getEntityRenderDispatcher().camera != null;
    }

    /** The box an entity's renderer culls it by (1.21.1 asked the entity; 1.21.2 moved it to the renderer). */
    static AABB cullingBox(Entity entity) {
        return ((com.rinkynooble.shaderscompanion.mixin.EntityRendererInvoker) Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(entity)).shaderscompanion$boundingBoxForCulling(entity);
    }

    /** The camera the submitted features face (name tags, flames, billboards): the view's own, as the frame sees it. */
    private void setCamera(Camera view, float partialTick) {
        this.camera.initialized = view.isInitialized();
        this.camera.pos = view.position();
        this.camera.blockPos = view.blockPosition();
        this.camera.entityPos = view.entity() != null ? view.entity().getPosition(partialTick) : view.position();
        this.camera.orientation = new Quaternionf(view.rotation());
    }

    /**
     * Draws an entity at x, y, z relative to the view's origin into the capture's sinks (its light is in the render state). Its shadow, outline, name tag
     * and leashes are left out (the views draw none of them, and the capture drops their render types anyway).
     */
    void entity(Entity entity, float partialTick, double x, double y, double z, int light) {
        EntityRenderDispatcher dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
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

    /** Draws a block entity with its block's corner at x, y, z relative to the view's origin. */
    void blockEntity(BlockEntity blockEntity, float partialTick, double x, double y, double z) {
        BlockEntityRenderDispatcher dispatcher = Minecraft.getInstance().getBlockEntityRenderDispatcher();
        try {
            BlockEntityRenderState state = dispatcher.tryExtractRenderState(blockEntity, partialTick, null);
            if (state == null) {
                return;
            }
            PoseStack poseStack = new PoseStack();
            poseStack.translate(x, y, z);
            dispatcher.submit(state, poseStack, this.storage, this.camera);
            this.features.renderAllFeatures();
        } finally {
            this.storage.clear();
        }
    }

    /** A new collection starts: lets the collector forget the render types it no longer sees. */
    static void nextCollection() {
        if (instance != null) {
            instance.storage.endFrame();
        }
    }

    /** Whether a render type draws triangles or quads with the entities' vertex layout or the blocks'. */
    static boolean entityLayout(RenderType type) {
        return (type.format() == DefaultVertexFormat.NEW_ENTITY || type.format() == DefaultVertexFormat.BLOCK)
                && (type.mode() == VertexFormat.Mode.QUADS || triangles(type));
    }

    static boolean triangles(RenderType type) {
        return type.mode() == VertexFormat.Mode.TRIANGLES;
    }
}
