package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.WorldClock;
import net.irisshaders.iris.gl.uniform.FloatSupplier;
import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gives shader packs the world's clock beside Oculus's own {@code frameTimeCounter}: {@code uniform float scWorldClock}
 * (API.md, "World clock"). A uniform needs no texture unit, and a pack running without the mod reads 0 from it.
 */
@Mixin(value = SystemTimeUniforms.class, remap = false)
public abstract class SystemTimeUniformsMixin {
    @Inject(method = "addSystemTimeUniforms", at = @At("TAIL"))
    private static void shaderscompanion$worldClock(UniformHolder uniforms, CallbackInfo ci) {
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "scWorldClock", (FloatSupplier) WorldClock::uniform);
    }
}
