package com.rinkynooble.shaderscompanion.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.rinkynooble.shaderscompanion.client.view.CaptureBufferSource;
import com.tacz.guns.client.model.bedrock.BedrockModel;
import com.tacz.guns.client.model.functional.MuzzleFlashRender;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.client.resource.pojo.display.gun.MuzzleFlash;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * TaCZ 1.1 takes a shot's muzzle flash pose once, from the first draw of the player's gun after the shot, and draws the
 * flash there until it is over. The mirror view draws the player's body before the game draws the gun in first person, so
 * that pose was the one of the gun in the body's hands, relative to the world's axes, and the first-person flash stood
 * away from the muzzle, depending on where the player looked. In the mod's views the flash is drawn at the gun as it is
 * drawn there, and TaCZ's own pose is left for the game's draw. Applied only to TaCZ 1.1 ({@code MixinPlugin}): 1.2 takes
 * the pose anew for each draw.
 */
@Mixin(value = MuzzleFlashRender.class, remap = false)
public abstract class TaczMuzzleFlashMixin {
    /** Set by a shot, taken back by the first draw of its flash: the next draw's pose is to be kept. */
    @Shadow
    private static boolean muzzleFlashStartMark;
    @Shadow
    private static Matrix3f muzzleFlashNormal;
    @Shadow
    private static Matrix4f muzzleFlashPose;

    @Shadow
    private static void doRender(int light, int overlay, MuzzleFlash muzzleFlash, long time) {
        throw new AssertionError();
    }

    @Inject(method = "renderMuzzleFlash(Lcom/tacz/guns/client/resource/GunDisplayInstance;Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/tacz/guns/client/model/bedrock/BedrockModel;J)V",
            at = @At("HEAD"), cancellable = true)
    private static void shaderscompanion$ownPoseInViews(GunDisplayInstance display, PoseStack poseStack, BedrockModel model, long time, CallbackInfo ci) {
        if (CaptureBufferSource.current() == null) {
            return;
        }
        ci.cancel();
        MuzzleFlash flash = display.getMuzzleFlash();
        if (flash == null) {
            return;
        }
        Matrix3f normal = new Matrix3f(poseStack.last().normal());
        Matrix4f pose = new Matrix4f(poseStack.last().pose());
        // After the gun, as TaCZ does it, and still inside this draw of it
        model.delegateRender((gunPose, buffer, context, light, overlay) -> {
            boolean mark = muzzleFlashStartMark;
            Matrix3f gameNormal = muzzleFlashNormal;
            Matrix4f gamePose = muzzleFlashPose;
            muzzleFlashNormal = normal;
            muzzleFlashPose = pose;
            try {
                doRender(light, overlay, flash, time);
            } finally {
                muzzleFlashStartMark = mark;
                muzzleFlashNormal = gameNormal;
                muzzleFlashPose = gamePose;
            }
        });
    }
}
