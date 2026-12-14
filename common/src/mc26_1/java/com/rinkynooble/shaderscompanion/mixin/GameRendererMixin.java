package com.rinkynooble.shaderscompanion.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.rinkynooble.shaderscompanion.client.FrameHook;
import com.rinkynooble.shaderscompanion.client.game.Frame;
import com.rinkynooble.shaderscompanion.client.game.Mc;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The frame hook on Minecraft 26.1 ({@link FrameHook} does the work): around {@code LevelRenderer.renderLevel} in
 * {@code GameRenderer.renderLevel}. Since 26.1 the camera is extracted into a render state first and the world render
 * gets the view rotation and the fog colour from it; the projection with view bobbing and nausea is a local of
 * {@code renderLevel} (the first Matrix4f), built just before the call.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @WrapOperation(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lorg/joml/Matrix4fc;Lcom/mojang/blaze3d/buffers/GpuBufferSlice;Lorg/joml/Vector4f;ZLnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;)V"
            )
    )
    private void shaderscompanion$aroundLevel(LevelRenderer levelRenderer, GraphicsResourceAllocator allocator, DeltaTracker deltaTracker,
                                              boolean renderBlockOutline, CameraRenderState cameraState, Matrix4fc view, GpuBufferSlice fog,
                                              Vector4f fogColor, boolean renderSky, ChunkSectionsToRender sections, Operation<Void> original,
                                              @Local(ordinal = 0) Matrix4f projection) {
        Camera camera = Mc.camera();
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(true);
        Frame.set(projection, fogColor);
        FrameHook.before(camera, partialTick, view);
        original.call(levelRenderer, allocator, deltaTracker, renderBlockOutline, cameraState, view, fog, fogColor, renderSky, sections);
        FrameHook.after(camera, partialTick);
    }
}
