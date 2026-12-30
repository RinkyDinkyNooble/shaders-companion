package com.rinkynooble.shaderscompanion.client.view;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.client.lamps.Lenses;
import com.rinkynooble.shaderscompanion.client.lamps.TaczGuns;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import java.util.List;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** Tells {@link Lenses} where the muzzle of a TaCZ gun and the lens of a lamp on it are, for the mixins into its draw of the gun. */
public final class TaczLenses {
    private TaczLenses() {
    }

    /**
     * The gun, or the attachment on it, is drawn with its muzzle or its lens at the end of {@code path}. It counts only while the game itself
     * draws the gun into the world: not for the mod's views, which draw the player's body with the gun first, nor for the shadow
     * map.
     *
     * @param muzzle whether the path is that of the gun's muzzle, for its flash and for a gun that doesn't show its lamp
     */
    public static void drawn(ItemStack stack, PoseStack poseStack, ItemDisplayContext context, List<BedrockPart> path, boolean muzzle) {
        if (!Lenses.wanted() || stack == null || path == null || !TaczGuns.held(context) || CaptureBufferSource.current() != null
                || ShadowRenderingState.areShadowsCurrentlyBeingRendered() || !muzzle && !TaczGuns.shines(stack)) {
            return;
        }
        poseStack.pushPose();
        for (BedrockPart part : path) {
            part.translateAndRotateAndScale(poseStack);
        }
        Lenses.drawn(poseStack.last().pose(), context.firstPerson(), RenderSystem.getProjectionMatrix(), muzzle);
        poseStack.popPose();
    }
}
