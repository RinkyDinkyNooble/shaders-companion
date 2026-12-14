package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.fog.Fog;
import com.rinkynooble.shaderscompanion.client.world.WorldClock;
import net.irisshaders.iris.gl.uniform.FloatSupplier;
import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Gives shader packs two uniforms beside Iris's own {@code frameTimeCounter}: the world's clock, {@code uniform float
 * scWorldClock} (API.md, "World clock"), and how much of the rain falls at the camera, {@code uniform float scRainHere}
 * (API.md, "Fog"). A uniform needs no texture unit, and a pack running without the mod reads 0 from it.
 */
@Mixin(value = SystemTimeUniforms.class, remap = false)
public abstract class SystemTimeUniformsMixin {
    @Inject(method = "addSystemTimeUniforms", at = @At("TAIL"))
    private static void shaderscompanion$uniforms(UniformHolder uniforms, CallbackInfo ci) {
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "scWorldClock", (FloatSupplier) WorldClock::uniform);
        uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "scRainHere", (FloatSupplier) Fog::rainUniform);
    }
}
