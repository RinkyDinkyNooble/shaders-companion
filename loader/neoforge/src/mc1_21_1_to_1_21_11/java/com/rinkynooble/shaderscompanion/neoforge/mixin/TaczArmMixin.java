package com.rinkynooble.shaderscompanion.neoforge.mixin;

import net.irisshaders.iris.uniforms.CapturedRenderingState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * TaCZ draws the player's arms inside the first-person gun ({@link TaczFirstPersonMixin} gives that the gun's item id):
 * the arms are drawn without it, as Minecraft draws a hand, so skin and sleeves take no material.
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.util.RenderHelper", remap = false)
public abstract class TaczArmMixin {
    @Unique
    private static int shaderscompanion$gunId;

    @Inject(method = "renderFirstPersonArm(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/entity/HumanoidArm;Lcom/mojang/blaze3d/vertex/PoseStack;ILnet/minecraft/client/renderer/MultiBufferSource;)V", at = @At("HEAD"))
    private static void shaderscompanion$armWithoutItem(CallbackInfo ci) {
        shaderscompanion$gunId = CapturedRenderingState.INSTANCE.getCurrentRenderedItem();
        CapturedRenderingState.INSTANCE.setCurrentRenderedItem(0);
    }

    @Inject(method = "renderFirstPersonArm(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/entity/HumanoidArm;Lcom/mojang/blaze3d/vertex/PoseStack;ILnet/minecraft/client/renderer/MultiBufferSource;)V", at = @At("RETURN"))
    private static void shaderscompanion$armDone(CallbackInfo ci) {
        CapturedRenderingState.INSTANCE.setCurrentRenderedItem(shaderscompanion$gunId);
    }
}
