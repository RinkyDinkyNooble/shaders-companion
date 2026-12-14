package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.client.FrameHook;
import com.rinkynooble.shaderscompanion.client.game.Frame;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The frame hook on Minecraft 1.20.1 ({@link FrameHook} does the work): around {@code LevelRenderer.renderLevel} in
 * {@code GameRenderer.renderLevel}. The pose the world is drawn with is the camera's rotation.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/vertex/PoseStack;FJZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;)V"
            )
    )
    private void shaderscompanion$beforeLevel(float partialTick, long finishNanos, PoseStack poseStack, CallbackInfo ci) {
        Frame.set(partialTick);
        FrameHook.before(((GameRenderer) (Object) this).getMainCamera(), partialTick, poseStack.last().pose());
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/vertex/PoseStack;FJZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void shaderscompanion$afterLevel(float partialTick, long finishNanos, PoseStack poseStack, CallbackInfo ci) {
        FrameHook.after(((GameRenderer) (Object) this).getMainCamera(), partialTick);
    }
}
