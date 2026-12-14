package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.light.CornerLight;
import com.rinkynooble.shaderscompanion.client.light.LightLeaks;
import me.jellysquid.mods.sodium.client.model.light.data.LightDataAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Embeddium's smooth lighting leaves out light from behind closed sides ({@link CornerLight} says which samples).
 * <p>
 * Embeddium counts mods with mixins into it as tainting it unless they depend on exactly one Embeddium version, so mods.toml
 * pins the version this is written against.
 */
@Mixin(targets = "me.jellysquid.mods.sodium.client.model.light.smooth.AoFaceData", remap = false)
public abstract class AoFaceDataMixin {
    @Unique
    private final CornerLight shaderscompanion$corners = new CornerLight();

    @Inject(method = "initLightData", at = @At("HEAD"))
    private void shaderscompanion$faceCell(LightDataAccess cache, BlockPos pos, Direction direction, boolean offset, CallbackInfo ci) {
        if (!LightLeaks.active) {
            shaderscompanion$corners.skipFace();
            return;
        }
        // The cell the face looks into
        int x = pos.getX() + (offset ? direction.getStepX() : 0);
        int y = pos.getY() + (offset ? direction.getStepY() : 0);
        int z = pos.getZ() + (offset ? direction.getStepZ() : 0);
        int word = cache.get(x, y, z);
        if (offset && LightDataAccess.unpackFO(word)) {
            // A face pressed against an opaque block takes the light of its own block, and the cells beside the opaque one
            // are a step further from it: left as it is
            shaderscompanion$corners.skipFace();
            return;
        }
        shaderscompanion$corners.beginFace(cache.getWorld(), x, y, z, direction, Math.max(LightDataAccess.unpackBL(word), LightDataAccess.unpackLU(word)), LightDataAccess.unpackSL(word));
    }

    /** Changes only the word each sample is read from, so it works beside other mods that change the same calls. */
    @ModifyArg(method = "initLightData", at = @At(value = "INVOKE",
            target = "Lme/jellysquid/mods/sodium/client/model/light/data/ArrayLightDataCache;getLightmap(I)I"))
    private int shaderscompanion$lightThroughOpenSides(int word) {
        if (!shaderscompanion$corners.active()
                || !shaderscompanion$corners.leavesOut(Math.max(LightDataAccess.unpackBL(word), LightDataAccess.unpackLU(word)), LightDataAccess.unpackSL(word))) {
            return word;
        }
        // The same cell without block light, sky light and its block's own glow
        return word & ~(LightDataAccess.packBL(15) | LightDataAccess.packSL(15) | LightDataAccess.packLU(15));
    }
}
