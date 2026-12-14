package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.rinkynooble.shaderscompanion.client.view.CaptureBufferSource;
import net.minecraft.client.renderer.feature.RenderTypeFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * While the mod draws an entity into its views, the feature renderers write its vertices into the capture's sinks
 * instead of the frame's staged GPU buffer (see CaptureBufferSource): since 26.2 there is no buffer source left to swap
 * in, and every render type the entity features draw goes through this one method as they prepare.
 */
@Mixin(RenderTypeFeatureRenderer.class)
public abstract class CaptureBuffersMixin {
    @Inject(method = "getVertexBuilder", at = @At("HEAD"), cancellable = true)
    private void shaderscompanion$captureBuffers(RenderType renderType, CallbackInfoReturnable<VertexConsumer> cir) {
        VertexConsumer sink = CaptureBufferSource.buffer(renderType);
        if (sink != null) {
            cir.setReturnValue(sink);
        }
    }
}
