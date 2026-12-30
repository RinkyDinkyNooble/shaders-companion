package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.client.lamps.Lenses;
import com.rinkynooble.shaderscompanion.client.lamps.TaczGuns;
import com.rinkynooble.shaderscompanion.client.view.CaptureBufferSource;
import com.tacz.guns.client.model.BedrockGunModel;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import java.util.List;
import net.irisshaders.iris.pathways.HandRenderer;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * TaCZ 1.1 puts the muzzle flash into the main buffer source and leaves it there. What TaCZ draws after it empties that
 * source: the player's arms on most guns, a casing in the air on others. On guns whose model has neither after the flash
 * (the Deagle, some of add-on packs) it waited until Oculus had finished the hand, and was drawn with the world's field of
 * view instead of the gun's: too near the middle of the screen with a wide field of view, too far from it through a scope.
 * The source is emptied here at the end of each first-person gun, while the hand's projection and the scope's stencil are
 * still set. Only the gun's own parts can be in it, as TaCZ empties it before it draws the gun. Applied only to TaCZ 1.1
 * ({@code MixinPlugin}): 1.2 draws the gun into the hand's own buffers.
 * <p>
 * Also says where the muzzle of a gun with a lamp is, for a gun that doesn't show the lamp itself ({@link TaczLensMixin}).
 */
@Mixin(value = BedrockGunModel.class, remap = false)
public abstract class TaczGunModelMixin {
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At(value = "INVOKE", target = "Lcom/tacz/guns/client/model/BedrockAnimatedModel;render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V",
                    shift = At.Shift.AFTER))
    private void shaderscompanion$drawFlashWithHand(CallbackInfo ci) {
        if (HandRenderer.INSTANCE.isActive()) {
            Minecraft.getInstance().renderBuffers().bufferSource().endBatch();
        }
    }

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;II)V",
            at = @At("HEAD"))
    private void shaderscompanion$muzzle(PoseStack poseStack, ItemStack gun, ItemDisplayContext context, RenderType type, int light, int overlay, CallbackInfo ci) {
        if (!Lenses.wanted() || !TaczGuns.held(context) || CaptureBufferSource.current() != null || ShadowRenderingState.areShadowsCurrentlyBeingRendered()
                || !TaczGuns.shines(gun)) {
            return;
        }
        List<BedrockPart> path = ((BedrockGunModel) (Object) this).getMuzzleFlashPosPath();
        if (path == null) {
            return;
        }
        poseStack.pushPose();
        for (BedrockPart part : path) {
            part.translateAndRotateAndScale(poseStack);
        }
        Lenses.drawn(poseStack.last().pose(), context.firstPerson(), RenderSystem.getProjectionMatrix(), true);
        poseStack.popPose();
    }
}
