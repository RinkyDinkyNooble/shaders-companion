package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.shaders.FogShape;
import com.mojang.blaze3d.systems.RenderSystem;
import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** With shaders off and the far terrain's debug view on, the terrain fog moves out to the far terrain's (FarTerrain#fogEnd). */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
    @Inject(method = "setupFog", at = @At("TAIL"))
    private static void shaderscompanion$farFog(Camera camera, FogRenderer.FogMode mode, float farPlaneDistance, boolean thickFog, float partialTick,
                                                CallbackInfo ci) {
        float end = mode == FogRenderer.FogMode.FOG_TERRAIN ? FarTerrain.fogEnd(camera, RenderSystem.getShaderFogEnd(), thickFog) : 0;
        if (end > 0) {
            RenderSystem.setShaderFogStart(end * FarTerrain.FOG_START);
            RenderSystem.setShaderFogEnd(end);
            RenderSystem.setShaderFogShape(FogShape.SPHERE);
        }
    }
}
