package com.rinkynooble.shaderscompanion.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.rinkynooble.shaderscompanion.client.CubeView;
import com.rinkynooble.shaderscompanion.client.Frame;
import com.rinkynooble.shaderscompanion.client.Lattice;
import com.rinkynooble.shaderscompanion.client.RainCover;
import com.rinkynooble.shaderscompanion.client.far.FarRenderer;
import com.rinkynooble.shaderscompanion.client.far.FarStore;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Draws the cube and mirror views (and updates the lattice, the rain cover and the far store, and draws the far terrain's
 * layer) each frame just before the world is rendered, outside Iris's world pass, and just after it shows the far
 * terrain's debug view and collects the entities for the next frame's views. The view matrix is the one the world is
 * drawn with (the camera's rotation; 1.20.1 passed it as the pose stack); the projection and the fog colour are the
 * world's too, taken from the same call (1.21.5 and later keep them only in GPU buffers).
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @WrapOperation(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;Z)V"
            )
    )
    private void shaderscompanion$aroundLevel(LevelRenderer levelRenderer, GraphicsResourceAllocator allocator, DeltaTracker deltaTracker,
                                              boolean renderBlockOutline, Camera camera, Matrix4f view, Matrix4f projection,
                                              Matrix4f cullingProjection, GpuBufferSlice fog, Vector4f fogColor, boolean renderSky,
                                              Operation<Void> original) {
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(true);
        Frame.set(projection, fogColor);
        Lattice.update(camera);
        RainCover.update(camera);
        FarStore.frame(camera);
        FarRenderer.render(camera, view);
        CubeView.renderFrame(camera, partialTick, new Matrix4f(view));
        original.call(levelRenderer, allocator, deltaTracker, renderBlockOutline, camera, view, projection, cullingProjection, fog, fogColor, renderSky);
        FarRenderer.overlay();
        CubeView.collectEntitiesAfterFrame(camera, partialTick);
    }
}
