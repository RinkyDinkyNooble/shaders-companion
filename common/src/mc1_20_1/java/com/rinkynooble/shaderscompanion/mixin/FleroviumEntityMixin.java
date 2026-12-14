package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.client.material.EmissiveParts;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import me.jellysquid.mods.sodium.client.render.immediate.model.EntityRenderer;
import net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Entity Texture Features (ETF) draws a texture's emissive overlay (a resource pack's {@code _e.png}: glowing eyes)
 * after the model part, from the end of Minecraft's ModelPart.render or of Embeddium's EntityRenderer.render. Flerovium
 * cancels the first at its start and draws the part with its own renderer, so neither end is reached and no overlay is
 * ever drawn. A part with something to glow ({@link EmissiveParts}) is handed to Embeddium's renderer here, which draws the
 * same vertices without Flerovium's back face culling, and ETF adds its overlay there as it does without Flerovium (both
 * through the same code, so their depths match). Every other part stays with Flerovium.
 * <p>
 * The mod's own views don't come through here: their vertex consumers aren't Embeddium buffer writers, which Flerovium
 * leaves to Minecraft's own code. Applied only when both mods are installed and Flerovium has this class
 * ({@code MixinPlugin}; checked against Flerovium 1.2.19 and ETF 7.2.7).
 */
@Pseudo
@Mixin(targets = "com.moepus.flerovium.functions.FastEntityRenderer", remap = false)
public abstract class FleroviumEntityMixin {
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/caffeinemc/mods/sodium/api/vertex/buffer/VertexBufferWriter;Lnet/minecraft/client/model/geom/ModelPart;III)V",
            at = @At("HEAD"), cancellable = true, require = 0)
    private static void shaderscompanion$emissiveParts(PoseStack poseStack, VertexBufferWriter writer, ModelPart part, int light, int overlay, int color,
                                                       CallbackInfo ci) {
        if (Config.EMISSIVE_TEXTURES.get() && EmissiveParts.glows(writer, part)) {
            ci.cancel();
            EntityRenderer.render(poseStack, writer, part, light, overlay, color);
        }
    }
}
