package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.light.DoorLight;
import me.jellysquid.mods.sodium.client.model.light.data.LightDataAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Embeddium works out each cell's light once per chunk mesh build (smooth and flat lighting, fluids). Cells near closed
 * doors take the light {@link DoorLight} worked out with the doors solid.
 */
@Mixin(value = LightDataAccess.class, remap = false)
public abstract class LightDataAccessMixin {
    @Unique
    private final DoorLight.Lookup shaderscompanion$doors = new DoorLight.Lookup();

    @Inject(method = "compute", at = @At("RETURN"), cancellable = true)
    private void shaderscompanion$doorLight(int x, int y, int z, CallbackInfoReturnable<Integer> cir) {
        if (!shaderscompanion$doors.covers(x, y, z)) {
            return;
        }
        int word = cir.getReturnValueI();
        long pos = BlockPos.asLong(x, y, z);
        int block = DoorLight.light(LightLayer.BLOCK, pos, LightDataAccess.unpackBL(word));
        int sky = DoorLight.light(LightLayer.SKY, pos, LightDataAccess.unpackSL(word));
        cir.setReturnValue(word & ~0xFF | LightDataAccess.packSL(sky) | LightDataAccess.packBL(block));
    }
}
