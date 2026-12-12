package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.client.Clouds;
import com.rinkynooble.shaderscompanion.client.CubeView;
import com.rinkynooble.shaderscompanion.client.Fluids;
import com.rinkynooble.shaderscompanion.client.Fog;
import com.rinkynooble.shaderscompanion.client.Lattice;
import com.rinkynooble.shaderscompanion.client.RainCover;
import com.rinkynooble.shaderscompanion.client.WorldClock;
import com.rinkynooble.shaderscompanion.client.far.FarRenderer;
import com.rinkynooble.shaderscompanion.client.far.FarStore;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the cube and mirror views (and updates the lattice, the rain cover, the clouds, the fluid table and the far store, and draws the far terrain's layer) each frame just before the world is
 * rendered, outside Oculus's world pass, and just after it shows the far terrain's debug view and collects the entities for the next frame's views.
 */
@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/vertex/PoseStack;FJZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;)V"
            )
    )
    private void shaderscompanion$beforeLevel(float partialTick, long finishNanos, PoseStack poseStack, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        WorldClock.frame(mc.level, mc.level == null ? 0L : mc.level.getGameTime(), partialTick, mc.isPaused());
        Lattice.update(((GameRenderer) (Object) this).getMainCamera());
        RainCover.update(((GameRenderer) (Object) this).getMainCamera());
        Clouds.frame(((GameRenderer) (Object) this).getMainCamera(), partialTick);
        Fog.frame(((GameRenderer) (Object) this).getMainCamera(), partialTick);
        Fluids.update(((GameRenderer) (Object) this).getMainCamera());
        FarStore.frame(((GameRenderer) (Object) this).getMainCamera());
        FarRenderer.render(((GameRenderer) (Object) this).getMainCamera(), poseStack.last().pose());
        CubeView.renderFrame(((GameRenderer) (Object) this).getMainCamera(), partialTick, new Matrix4f(poseStack.last().pose()));
    }

    @Inject(
            method = "renderLevel",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/LevelRenderer;renderLevel(Lcom/mojang/blaze3d/vertex/PoseStack;FJZLnet/minecraft/client/Camera;Lnet/minecraft/client/renderer/GameRenderer;Lnet/minecraft/client/renderer/LightTexture;Lorg/joml/Matrix4f;)V",
                    shift = At.Shift.AFTER
            )
    )
    private void shaderscompanion$afterLevel(float partialTick, long finishNanos, PoseStack poseStack, CallbackInfo ci) {
        FarRenderer.overlay();
        CubeView.collectEntitiesAfterFrame(((GameRenderer) (Object) this).getMainCamera(), partialTick);
    }
}
