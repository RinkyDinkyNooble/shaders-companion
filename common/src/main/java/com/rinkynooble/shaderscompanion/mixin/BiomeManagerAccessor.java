package com.rinkynooble.shaderscompanion.mixin;

import net.minecraft.world.level.biome.BiomeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The hash of the world's seed a server sends when the player enters it: tells its worlds apart for the far store. */
@Mixin(BiomeManager.class)
public interface BiomeManagerAccessor {
    @Accessor("biomeZoomSeed")
    long shaderscompanion$hashedSeed();
}
