package com.rinkynooble.shaderscompanion.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** What an entity rides, set without mounting it: for distant entities, which are in no level. */
@Mixin(Entity.class)
public interface EntityRidingAccessor {
    @Accessor("vehicle")
    void shaderscompanion$setVehicle(Entity vehicle);
}
