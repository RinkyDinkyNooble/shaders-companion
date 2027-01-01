package com.rinkynooble.shaderscompanion.client.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import java.util.List;
import net.irisshaders.batchedentityrendering.impl.FullyBufferedMultiBufferSource;
import net.irisshaders.batchedentityrendering.impl.RenderBuffersExt;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.IrisRenderSystem;
import net.irisshaders.iris.mixin.LevelRendererAccessor;
import net.irisshaders.iris.pipeline.ShaderRenderingPipeline;
import net.irisshaders.iris.pipeline.programs.ExtendedShader;
import net.irisshaders.iris.pipeline.programs.ShaderKey;
import net.irisshaders.iris.shadows.ShadowRenderTargets;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * Draws the beams of flashlights as Oculus draws the sun's shadow map: its own step, with the pack's shadow program, seen from
 * each lamp in turn. So whatever casts a shadow in sunlight does in a beam: swaying plants, glass and water with their
 * colours, mobs, other mods' blocks. Each picture is handed to {@link LampView}, and the map is cleared again, so the sun's
 * comes out as without this. The pack tells a beam from the sun by the projection, which has a perspective ({@link #projection}).
 * Called by {@code ShadowRendererMixin}, in Oculus's shadow step. Render thread only.
 */
public final class SunBeams {
    private SunBeams() {
    }

    /**
     * Before the sun's map is drawn.
     *
     * @param buffers     the shadow step's own, which hold its entities
     * @param batching    the same, or null
     * @param translucent whether the pack wants glass and water in the shadow map
     */
    public static void draw(LevelRendererAccessor level, Camera camera, ShadowRenderTargets targets, RenderBuffers buffers, RenderBuffersExt batching, boolean translucent) {
        LampView.sunStep(beams -> drawAll(level, camera, targets, buffers, batching, translucent, beams));
    }

    /** Whether the pack takes the beams from the step, and none shines now. */
    public static boolean none() {
        return LampView.sunStepIdle();
    }

    /**
     * Whether the pack's shadow program writes images, and with them what it meets in the world (ABZA's "World-space reflections"
     * find the player that way). Oculus works it out for its own {@code packHasVoxelization} and then never sets that. If it can't
     * be told, it does.
     */
    public static boolean packRecords() {
        return !(Iris.getPipelineManager().getPipelineNullable() instanceof ShaderRenderingPipeline pipeline)
                || writesImages(pipeline, ShaderKey.SHADOW_ENTITIES_CUTOUT) || writesImages(pipeline, ShaderKey.SHADOW_TERRAIN_CUTOUT);
    }

    private static boolean writesImages(ShaderRenderingPipeline pipeline, ShaderKey program) {
        return !(pipeline.getShaderMap().getShader(program) instanceof ExtendedShader shader) || shader.hasActiveImages();
    }

    private static void drawAll(LevelRendererAccessor level, Camera camera, ShadowRenderTargets targets, RenderBuffers buffers, RenderBuffersExt batching,
                                boolean translucent, List<LampView.Beam> beams) throws IllegalAccessException {
        Minecraft mc = Minecraft.getInstance();
        Vec3 at = ClientCalls.position(camera);
        // A quarter of the map holds what is solid: at most as many pixels as a beam's own map has
        int size = Math.min(targets.getResolution(), 2 * LampView.SIZE);
        Matrix4f sunProjection = ShadowRenderer.PROJECTION;
        Matrix4f sunModelView = ShadowRenderer.MODELVIEW;
        Frustum sunFrustum = ShadowRenderer.FRUSTUM;
        boolean occlusion = mc.smartCull;
        boolean clouds = level.shouldRegenerateClouds();
        mc.smartCull = false;
        RenderSystem.disableCull();
        try {
            for (LampView.Beam beam : beams) {
                try {
                    drawOne(mc, level, camera, at, buffers, batching, translucent, beam, size);
                    LampView.keep(beam, targets.getDepthTexture().getTextureId(), targets.getColorTextureId(0), size / 2);
                } finally {
                    clear(targets);
                }
            }
        } finally {
            mc.smartCull = occlusion;
            level.setShouldRegenerateClouds(clouds);
            ShadowRenderer.PROJECTION = sunProjection;
            ShadowRenderer.MODELVIEW = sunModelView;
            ShadowRenderer.FRUSTUM = sunFrustum;
            RenderSystem.enableCull();
            mc.getMainRenderTarget().bindWrite(false);
            RenderSystem.viewport(0, 0, targets.getResolution(), targets.getResolution());
        }
    }

    /** What the step does for the sun ({@code ShadowRenderer.renderShadows}), from a lamp. */
    private static void drawOne(Minecraft mc, LevelRendererAccessor level, Camera camera, Vec3 at, RenderBuffers buffers, RenderBuffersExt batching, boolean translucent,
                                LampView.Beam beam, int size) throws IllegalAccessException {
        PoseStack modelView = new PoseStack();
        modelView.last().pose().set(beam.axes()).translate((float) (at.x - beam.place().x), (float) (at.y - beam.place().y), (float) (at.z - beam.place().z));
        modelView.last().normal().set(new Matrix3f(beam.axes()));
        // From the lamp's place, or the search for chunks starts at the camera and finds none around a lamp far off
        Frustum frustum = new Frustum(beam.axes(), beam.projection());
        frustum.prepare(beam.place().x, beam.place().y, beam.place().z);
        Matrix4f projection = projection(beam, modelView.last().pose());
        ShadowRenderer.PROJECTION = projection;
        ShadowRenderer.MODELVIEW = new Matrix4f(modelView.last().pose());
        ShadowRenderer.FRUSTUM = frustum;

        ((LevelRenderer) level).needsUpdate();
        level.invokeSetupRender(camera, frustum, false, false);
        IrisRenderSystem.setShadowProjection(projection);
        try {
            RenderSystem.viewport(0, 0, size, size);
            for (RenderType layer : List.of(RenderType.solid(), RenderType.cutout(), RenderType.cutoutMipped())) {
                level.invokeRenderChunkLayer(layer, modelView, at.x, at.y, at.z, projection);
            }
            RenderSystem.viewport(0, 0, size, size);
            // The pack's shadow program leaves out what is nearer to the lamp than its holder's hand and gun
            GL11C.glEnable(GL30C.GL_CLIP_DISTANCE0);
            try {
                drawEntities(mc, level, camera, at, buffers, batching, beam, frustum, modelView);
            } finally {
                GL11C.glDisable(GL30C.GL_CLIP_DISTANCE0);
            }
            if (translucent) {
                RenderSystem.viewport(0, 0, size, size);
                level.invokeRenderChunkLayer(RenderType.translucent(), modelView, at.x, at.y, at.z, projection);
            }
        } finally {
            IrisRenderSystem.restorePlayerProjection();
        }
    }

    /**
     * The mobs and block entities in the beam, whether the pack has them in the sun's map or not. Those the game doesn't draw,
     * as they are too far from the camera, cast no shadow; nor does whom the camera looks through in the light they hold.
     */
    private static void drawEntities(Minecraft mc, LevelRendererAccessor level, Camera camera, Vec3 at, RenderBuffers buffers, RenderBuffersExt batching, LampView.Beam beam,
                                     Frustum frustum, PoseStack modelView) throws IllegalAccessException {
        float partialTick = CapturedRenderingState.INSTANCE.getRealTickDelta();
        MultiBufferSource.BufferSource source = buffers.bufferSource();
        if (batching != null) {
            batching.beginLevelRendering();
        }
        try {
            EntityRenderDispatcher dispatcher = level.getEntityRenderDispatcher();
            Entity holder = beam.held() ? camera.getEntity() : null;
            for (Entity entity : level.getLevel().entitiesForRendering()) {
                if (entity != holder && !entity.isSpectator() && dispatcher.shouldRender(entity, frustum, at.x, at.y, at.z)) {
                    level.invokeRenderEntity(entity, at.x, at.y, at.z, partialTick, modelView, source);
                }
            }
            SodiumTerrain terrain = SodiumTerrain.current();
            double most = Config.LIGHTS_BLOCK_ENTITY_DISTANCE.get();
            if (terrain != null && most > 0.0) {
                BlockEntityRenderDispatcher blocks = mc.getBlockEntityRenderDispatcher();
                terrain.blockEntities(at, beam.seen(), most * most, some -> {
                    if (some == null) {
                        return;
                    }
                    for (BlockEntity one : some) {
                        if (one != null && !one.isRemoved() && EntityCapture.visible(one, at, beam.seen())
                                && one.getBlockPos().distToCenterSqr(at) <= most * most) {
                            BlockPos pos = one.getBlockPos();
                            modelView.pushPose();
                            modelView.translate(pos.getX() - at.x, pos.getY() - at.y, pos.getZ() - at.z);
                            blocks.render(one, partialTick, modelView, source);
                            modelView.popPose();
                        }
                    }
                });
            }
            if (source instanceof FullyBufferedMultiBufferSource all) {
                all.readyUp();
            }
            source.endBatch();
        } finally {
            if (batching != null) {
                batching.endLevelRendering();
            }
        }
    }

    /**
     * What the pack's shadow program gets as the projection: the beam's, and in the last column's x, y and w, which a perspective
     * leaves at 0, the camera's place as the lamp sees it. The program knows the player's own model by it.
     */
    private static Matrix4f projection(LampView.Beam beam, Matrix4f modelView) {
        return new Matrix4f(beam.projection()).m30(modelView.m30()).m31(modelView.m31()).m33(modelView.m32());
    }

    /** The shadow map as Oculus clears it before the step (its {@code beginLevelRendering}). */
    private static void clear(ShadowRenderTargets targets) {
        targets.getDepthSourceFb().bind();
        RenderSystem.depthMask(true);
        RenderSystem.colorMask(true, true, true, true);
        RenderSystem.disableScissor();
        RenderSystem.clearColor(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.clearDepth(1.0);
        RenderSystem.clear(GL11C.GL_COLOR_BUFFER_BIT | GL11C.GL_DEPTH_BUFFER_BIT, false);
    }
}
