package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.view.CaptureBufferSource;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * TaCZ 1.2 draws a gun held in third person, on the ground or in a frame from a static mesh of its own (its client
 * setting for static item gun VBOs, on by default), not through the buffer source it is given, so the mod's views never
 * got those vertices: the player's gun was missing from the mirror view and other players' and mobs' guns from the cube.
 * While the mod draws an entity into its views, TaCZ is told the static mesh is unsupported here, and it draws the gun
 * through the buffer source as TaCZ 1.1 always did. So it is for the local player's own gun in the shadow map while they
 * look through their own eyes: a static mesh keeps the entity id of whoever held the gun when it was made, and a shader
 * pack goes by the id to keep the player's model from shading what they hold. The main view keeps TaCZ's static mesh.
 * Applied only when TaCZ has this class ({@code MixinPlugin}: TaCZ 1.2.x; 1.1.8 has no static mesh and needs nothing; checked against
 * 1.2.0-hotfix for Forge 1.20.1, which added it).
 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.renderer.item.ExternalGunItemVboRenderer", remap = false)
public abstract class TaczGunVboMixin {
    /** TaCZ's StaticGunRenderResult.UNSUPPORTED, read once; null if it can't be (then TaCZ draws as it would). */
    @Unique
    private static Object shaderscompanion$unsupported;
    @Unique
    private static boolean shaderscompanion$looked;

    @Inject(method = "tryRender(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)Lcom/tacz/guns/client/renderer/item/StaticGunRenderResult;",
            at = @At("HEAD"), cancellable = true)
    private static void shaderscompanion$noStaticMeshInViews(ItemStack stack, ItemDisplayContext context, boolean lod, PoseStack poseStack,
                                                            MultiBufferSource buffers, int light, int overlay, CallbackInfoReturnable<Object> cir) {
        if (CaptureBufferSource.current() == null && !shaderscompanion$ownGunInShadowMap(stack, context)) {
            return;
        }
        if (!shaderscompanion$looked) {
            shaderscompanion$looked = true;
            try {
                shaderscompanion$unsupported = Class.forName("com.tacz.guns.client.renderer.item.StaticGunRenderResult").getField("UNSUPPORTED").get(null);
            } catch (ReflectiveOperationException | RuntimeException e) {
                ShadersCompanion.LOGGER.warn("Shaders Companion: TaCZ's static gun meshes can't be turned off in the views ({}); held guns may be missing there", e.toString());
            }
        }
        if (shaderscompanion$unsupported != null) {
            cir.setReturnValue(shaderscompanion$unsupported);
        }
    }

    @Unique
    private static boolean shaderscompanion$ownGunInShadowMap(ItemStack stack, ItemDisplayContext context) {
        if (context != ItemDisplayContext.THIRD_PERSON_RIGHT_HAND || !ShadowRenderingState.areShadowsCurrentlyBeingRendered()) {
            return false;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null && stack == player.getMainHandItem() && Minecraft.getInstance().options.getCameraType().isFirstPerson();
    }
}
