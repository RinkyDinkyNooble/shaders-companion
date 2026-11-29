package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** With shaders off and the far terrain's debug view on, the terrain fog moves out to the far terrain's (FarTerrain#adjustFog). */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
    @Inject(method = "setupFog", at = @At("TAIL"))
    private static void shaderscompanion$farFog(Camera camera, FogRenderer.FogMode mode, float farPlaneDistance, boolean thickFog, float partialTick,
                                                CallbackInfo ci) {
        FarTerrain.adjustFog(camera, mode, thickFog);
    }
}
