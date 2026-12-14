package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.view.MirrorShadows;
import net.irisshaders.iris.shadows.frustum.advanced.AdvancedShadowCullingFrustum;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Iris's shadow pass draws only what can cast a shadow into the main view. While the mirror view is drawn, what can
 * cast a shadow into the mirror view is kept too, so reflections of what is behind the player keep their shadows (see
 * {@link MirrorShadows}). Every check takes a box relative to the camera. The box tests (entities, block entities,
 * Sodium's section tree) run after Iris's shadow distance check; Iris 1.8 tests Sodium's chunk sections on their own
 * (testSection, testSectionExpanded: a section's centre and its padded half size), which Oculus's 1.20.1 build didn't.
 * Iris 1.8's box test answers -3 for outside, -2 inside and -1 for crossing the frustum's edge (Oculus's 0 or 2): a kept
 * box answers -1, so what lies inside it is still tested.
 */
@Mixin(value = AdvancedShadowCullingFrustum.class, remap = false)
public abstract class ShadowCullingMixin {
    /** Sodium's padded half size of a chunk section (Viewport.CHUNK_SECTION_PADDED_RADIUS). */
    private static final float SECTION_RADIUS = 9.125F;

    @Shadow
    @Final
    private Vector3f shadowLightVectorFromOrigin;

    @Inject(method = "checkCornerVisibility", at = @At("RETURN"), cancellable = true)
    private void shaderscompanion$keepMirrorCasters(float minX, float minY, float minZ, float maxX, float maxY, float maxZ,
                                                    CallbackInfoReturnable<Integer> cir) {
        if (cir.getReturnValueI() == -3 && MirrorShadows.casts(this.shadowLightVectorFromOrigin, minX, minY, minZ, maxX, maxY, maxZ)) {
            cir.setReturnValue(-1);
        }
    }

    @Inject(method = "checkCornerVisibilityBool", at = @At("RETURN"), cancellable = true)
    private void shaderscompanion$keepMirrorCastersBool(float minX, float minY, float minZ, float maxX, float maxY, float maxZ,
                                                        CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() && MirrorShadows.casts(this.shadowLightVectorFromOrigin, minX, minY, minZ, maxX, maxY, maxZ)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "testSection", at = @At("RETURN"), cancellable = true)
    private void shaderscompanion$keepMirrorSections(float x, float y, float z, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() && MirrorShadows.casts(this.shadowLightVectorFromOrigin, x - SECTION_RADIUS, y - SECTION_RADIUS, z - SECTION_RADIUS,
                x + SECTION_RADIUS, y + SECTION_RADIUS, z + SECTION_RADIUS)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "testSectionExpanded", at = @At("RETURN"), cancellable = true)
    private void shaderscompanion$keepMirrorSectionsExpanded(float x, float y, float z, float extend, CallbackInfoReturnable<Boolean> cir) {
        float r = SECTION_RADIUS + extend;
        if (!cir.getReturnValueZ() && MirrorShadows.casts(this.shadowLightVectorFromOrigin, x - r, y - r, z - r, x + r, y + r, z + r)) {
            cir.setReturnValue(true);
        }
    }
}
