package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.view.SodiumTerrain;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sodium's chunk update for the main view starts (after its visibility pass has made this frame's build queues): the
 * cube's unbuilt sections are queued then ({@link SodiumTerrain#beforeChunkUpdate}). Not during Iris's shadow pass, which
 * keeps queues of its own and skips the update.
 */
@Mixin(value = RenderSectionManager.class, remap = false)
public abstract class SodiumChunkUpdateMixin {
    @Inject(method = "updateChunks", at = @At("HEAD"))
    private void shaderscompanion$queueCubeSections(Viewport viewport, boolean updateImmediately, CallbackInfo ci) {
        if (!ShadowRenderingState.areShadowsCurrentlyBeingRendered()) {
            SodiumTerrain.beforeChunkUpdate((RenderSectionManager) (Object) this);
        }
    }
}
