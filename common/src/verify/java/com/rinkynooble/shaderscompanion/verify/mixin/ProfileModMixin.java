package com.rinkynooble.shaderscompanion.verify.mixin;

import com.rinkynooble.shaderscompanion.client.view.CubeView;
import com.rinkynooble.shaderscompanion.verify.PassProfiler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Dev-only (-PdevProfile): marks in the mod's own frame hook. */
@Mixin(value = CubeView.class, remap = false)
public abstract class ProfileModMixin {
    @Inject(method = "renderFrame", at = @At("HEAD"))
    private static void shaderscompanion$views(CallbackInfo ci) {
        PassProfiler.mark("mod views setup (plane search, builds, entities)");
    }

    @Inject(method = "drawFace", at = @At("HEAD"))
    private static void shaderscompanion$face(CallbackInfo ci) {
        PassProfiler.mark("mod cube faces");
    }

    @Inject(method = "drawViews", at = @At(value = "INVOKE", target = "Lcom/rinkynooble/shaderscompanion/client/view/MirrorView;draw(Lnet/minecraft/world/phys/Vec3;Lcom/rinkynooble/shaderscompanion/client/view/SodiumTerrain;Z)V"))
    private static void shaderscompanion$mirror(CallbackInfo ci) {
        PassProfiler.mark("mod mirror planes");
    }

    @Inject(method = "drawViews", at = @At(value = "INVOKE", target = "Lcom/rinkynooble/shaderscompanion/client/view/GpuTimer;end()V", ordinal = 0))
    private static void shaderscompanion$info(CallbackInfo ci) {
        PassProfiler.mark("mod info textures, state restore");
    }

    @Inject(method = "renderFrame", at = @At("RETURN"))
    private static void shaderscompanion$done(CallbackInfo ci) {
        PassProfiler.mark("game renderLevel setup (after mod hook)");
    }
}
