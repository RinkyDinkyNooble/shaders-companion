package com.rinkynooble.shaderscompanion.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.joml.Vector4f;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * With shaders off and the far terrain's debug view on, the terrain fog moves out to the far terrain's
 * (FarTerrain#fogEnd): once vanilla has set this frame's fog distances, before they go to the GPU and to Sodium (which
 * reads them at the buffer update after this). The fog is the larger of two: the environment's (a sphere) and the render
 * distance's (a cylinder); both get the far range, which together make the sphere. An environment's fog that closes in
 * before the render distance does is thick.
 */
@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
    @Inject(method = "setupFog", at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/fog/FogData;renderDistanceEnd:F",
            opcode = Opcodes.PUTFIELD, shift = At.Shift.AFTER))
    private void shaderscompanion$farFog(Camera camera, int renderDistance, DeltaTracker deltaTracker, float darken, ClientLevel level,
                                         CallbackInfoReturnable<Vector4f> cir, @Local FogData fog) {
        boolean thickFog = fog.environmentalEnd < fog.renderDistanceEnd || ClientCalls.bossFog();
        float end = FarTerrain.fogEnd(camera, fog.renderDistanceEnd, thickFog);
        if (end > 0) {
            fog.environmentalStart = end * FarTerrain.FOG_START;
            fog.environmentalEnd = end;
            fog.renderDistanceStart = end * FarTerrain.FOG_START;
            fog.renderDistanceEnd = end;
        }
    }
}
