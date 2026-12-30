package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.client.view.TaczLenses;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.model.functional.BeamRenderer;
import java.util.List;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Where the lens of a lamp on a gun is ({@link TaczLenses}): TaCZ draws the beam of an attachment from its model's
 * {@code laser_beam} bone, along the bone's -Z, for lasers and for lamps that make their own beam invisible alike. Applied only to
 * TaCZ 1.1 ({@code MixinPlugin}); 1.2 hands its method the buffers too ({@link TaczLens12Mixin}).
 */
@Mixin(value = BeamRenderer.class, remap = false)
public abstract class TaczLensMixin {
    @Inject(method = "renderLaserBeam(Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Ljava/util/List;)V",
            at = @At("HEAD"))
    private static void shaderscompanion$lens(ItemStack stack, PoseStack poseStack, ItemDisplayContext context, List<BedrockPart> path, CallbackInfo ci) {
        TaczLenses.drawn(stack, poseStack, context, path, false);
    }
}
