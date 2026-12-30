package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.client.lamps.Lenses;
import com.rinkynooble.shaderscompanion.client.lamps.TaczGuns;
import com.rinkynooble.shaderscompanion.client.view.CaptureBufferSource;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.model.functional.BeamRenderer;
import java.util.List;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Where the lens of a lamp on a gun is ({@link Lenses}): TaCZ draws the beam of an attachment from its model's
 * {@code laser_beam} bone, along the bone's -Z, for lasers and for lamps that make their own beam invisible alike. The pose
 * is taken here only while the game itself draws the gun into the world, not for the mod's views, which draw the player's
 * body with the gun first, nor for the shadow map. TaCZ 1.1 and 1.2 hand over different arguments, so of the two injections
 * one applies.
 */
@Mixin(value = BeamRenderer.class, remap = false)
public abstract class TaczLensMixin {
    @Inject(method = "renderLaserBeam(Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Ljava/util/List;)V",
            at = @At("HEAD"), require = 0)
    private static void shaderscompanion$lens(ItemStack stack, PoseStack poseStack, ItemDisplayContext context, List<BedrockPart> path, CallbackInfo ci) {
        shaderscompanion$tell(stack, poseStack, context, path);
    }

    @Inject(method = "renderLaserBeam(Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Ljava/util/List;Lnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At("HEAD"), require = 0)
    private static void shaderscompanion$lens12(ItemStack stack, PoseStack poseStack, ItemDisplayContext context, List<BedrockPart> path, MultiBufferSource buffers,
                                                CallbackInfo ci) {
        shaderscompanion$tell(stack, poseStack, context, path);
    }

    @Unique
    private static void shaderscompanion$tell(ItemStack stack, PoseStack poseStack, ItemDisplayContext context, List<BedrockPart> path) {
        if (!Lenses.wanted() || stack == null || path == null || !TaczGuns.held(context) || CaptureBufferSource.current() != null
                || ShadowRenderingState.areShadowsCurrentlyBeingRendered() || !TaczGuns.shines(stack)) {
            return;
        }
        poseStack.pushPose();
        for (BedrockPart part : path) {
            part.translateAndRotateAndScale(poseStack);
        }
        Lenses.drawn(poseStack.last().pose(), context.firstPerson(), RenderSystem.getProjectionMatrix(), false);
        poseStack.popPose();
    }
}
