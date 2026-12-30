package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.levels.OculusLoader;
import net.irisshaders.iris.Iris;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The shader levels' first choice, before Oculus compiles a pack. Applied only while there is a levels file. */
@Mixin(value = Iris.class, remap = false)
public abstract class LevelsStartMixin {
    @Inject(method = "onRenderSystemInit", at = @At("RETURN"))
    private static void shaderscompanion$chooseLevel(CallbackInfo ci) {
        OculusLoader.started();
    }
}
