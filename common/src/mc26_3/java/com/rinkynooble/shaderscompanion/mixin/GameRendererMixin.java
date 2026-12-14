package com.rinkynooble.shaderscompanion.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.rinkynooble.shaderscompanion.client.FrameHook;
import com.rinkynooble.shaderscompanion.client.game.Frame;
import com.rinkynooble.shaderscompanion.client.game.Mc;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The frame hook on Minecraft 26.3 ({@link FrameHook} does the work): around {@code LevelRenderer.render} in
 * {@code GameRenderer.renderLevel()}, which since 26.3 takes no delta tracker (the partial tick comes from the game's
 * own) and no view matrix (the camera's render state holds it). The projection with view bobbing and nausea is a local
 * of {@code renderLevel} (the first Matrix4f), built just before the call.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @WrapOperation(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;render(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Lorg/joml/Vector4f;ZZ)V"
            )
    )
    private void shaderscompanion$aroundLevel(LevelRenderer levelRenderer, GraphicsResourceAllocator allocator, boolean renderBlockOutline,
                                              CameraRenderState cameraState, GpuBufferSlice fog, Vector4f fogColor, boolean renderSky,
                                              boolean consistentDepth, Operation<Void> original, @Local(ordinal = 0) Matrix4f projection) {
        Camera camera = Mc.camera();
        float partialTick = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
        Frame.set(projection, fogColor);
        FrameHook.before(camera, partialTick, cameraState.viewRotationMatrix);
        original.call(levelRenderer, allocator, renderBlockOutline, cameraState, fog, fogColor, renderSky, consistentDepth);
        FrameHook.after(camera, partialTick);
    }
}
