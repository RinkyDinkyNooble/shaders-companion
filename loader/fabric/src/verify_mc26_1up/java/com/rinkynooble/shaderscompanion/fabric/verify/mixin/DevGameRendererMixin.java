package com.rinkynooble.shaderscompanion.fabric.verify.mixin;

import com.rinkynooble.shaderscompanion.verify.DevRun;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Dev runs only: a frame starts and ends (NeoForge's frame events), for the dev checks' frame timing (26.3 drops render's arguments). */
@Mixin(GameRenderer.class)
public abstract class DevGameRendererMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void shaderscompanion$frameStart(CallbackInfo ci) {
        DevRun.onRenderTick(true);
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void shaderscompanion$frameEnd(CallbackInfo ci) {
        DevRun.onRenderTick(false);
    }
}
