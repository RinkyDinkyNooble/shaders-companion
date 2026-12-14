package com.rinkynooble.shaderscompanion.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.rinkynooble.shaderscompanion.client.FrameHook;
import com.rinkynooble.shaderscompanion.client.game.Frame;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The frame hook on Minecraft 1.21.11 ({@link FrameHook} does the work): around {@code LevelRenderer.renderLevel} in
 * {@code GameRenderer.renderLevel}, which passes the camera's rotation, the projection and the fog colour (since 1.21.5
 * Minecraft keeps the last two only in GPU buffers).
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
        FrameHook.before(camera, partialTick, view);
        original.call(levelRenderer, allocator, deltaTracker, renderBlockOutline, camera, view, projection, cullingProjection, fog, fogColor, renderSky);
        FrameHook.after(camera, partialTick);
    }
}
