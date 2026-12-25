package com.rinkynooble.shaderscompanion.mixin;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.network.syncher.SynchedEntityData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** An entity's synced data items by their numbers (distant entities send the ones that changed). */
@Mixin(SynchedEntityData.class)
public interface SynchedEntityDataAccessor {
    @Accessor("itemsById")
    Int2ObjectMap<SynchedEntityData.DataItem<?>> shaderscompanion$itemsById();
}
