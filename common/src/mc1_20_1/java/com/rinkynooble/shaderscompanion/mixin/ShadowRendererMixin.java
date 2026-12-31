package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.view.SunBeams;
import net.irisshaders.batchedentityrendering.impl.RenderBuffersExt;
import net.irisshaders.iris.mixin.LevelRendererAccessor;
import net.irisshaders.iris.shadows.ShadowRenderTargets;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.RenderBuffers;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Oculus's shadow step draws the sun's shadow map. Before it does, the beams of flashlights are drawn into the same map, one
 * after the other ({@link SunBeams}): the step has begun, its buffers are in place, and nothing of the sun's is drawn yet.
 */
@Mixin(value = ShadowRenderer.class, remap = false)
public abstract class ShadowRendererMixin {
    @Shadow
    @Final
    private ShadowRenderTargets targets;
    @Shadow
    @Final
    private RenderBuffers buffers;
    @Shadow
    @Final
    private RenderBuffersExt renderBuffersExt;
    @Shadow
    @Final
    private boolean shouldRenderTranslucent;
    @Shadow
    private boolean packHasVoxelization;

    /** Where there is no sky the pack has the step for the beams alone, or for what its shadow program records of the world. */
    @Inject(method = "renderShadows", at = @At("HEAD"), cancellable = true)
    private void shaderscompanion$notForNothing(LevelRendererAccessor levelRenderer, Camera playerCamera, CallbackInfo ci) {
        if (!this.packHasVoxelization && !levelRenderer.getLevel().dimensionType().hasSkyLight() && SunBeams.none()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderShadows", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/irisshaders/iris/shadows/ShadowRenderer;createShadowFrustum(FLnet/irisshaders/iris/shadows/frustum/FrustumHolder;)Lnet/irisshaders/iris/shadows/frustum/FrustumHolder;"))
    private void shaderscompanion$beamsFirst(LevelRendererAccessor levelRenderer, Camera playerCamera, CallbackInfo ci) {
        SunBeams.draw(levelRenderer, playerCamera, this.targets, this.buffers, this.renderBuffersExt, this.shouldRenderTranslucent);
    }
}
