package com.rinkynooble.shaderscompanion.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.rinkynooble.shaderscompanion.client.CubeView;
import com.rinkynooble.shaderscompanion.client.Lattice;
import com.rinkynooble.shaderscompanion.client.RainCover;
import com.rinkynooble.shaderscompanion.client.far.FarRenderer;
import com.rinkynooble.shaderscompanion.client.far.FarStore;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Draws the cube and mirror views (and updates the lattice, the rain cover and the far store, and draws the far terrain's
 * layer) each frame just before the world is rendered, outside Iris's world pass, and just after it shows the far
 * terrain's debug view and collects the entities for the next frame's views. The view matrix is the one the world is
 * drawn with (the camera's rotation; 1.20.1 passed it as the pose stack).
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @WrapOperation(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lnet/minecraft/client/DeltaTracker;ZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V"
            )
    )
    private void shaderscompanion$aroundLevel(LevelRenderer levelRenderer, DeltaTracker deltaTracker, boolean renderBlockOutline, Camera camera,
                                              GameRenderer gameRenderer, LightTexture lightTexture, Matrix4f view, Matrix4f projection,
                                              Operation<Void> original) {
        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(true);
        Lattice.update(camera);
        RainCover.update(camera);
        FarStore.frame(camera);
        FarRenderer.render(camera, view);
        CubeView.renderFrame(camera, partialTick, new Matrix4f(view));
        original.call(levelRenderer, deltaTracker, renderBlockOutline, camera, gameRenderer, lightTexture, view, projection);
        FarRenderer.overlay();
        CubeView.collectEntitiesAfterFrame(camera, partialTick);
    }
}
