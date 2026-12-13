package com.rinkynooble.shaderscompanion;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

/** Minecraft's own biomes, as a new world has them but for their tags, which come with a running game. In the words of Minecraft 1.20.1 to 26.2. */
public final class VanillaBiomes {
    private VanillaBiomes() {
    }

    public static Holder<Biome> of(ResourceKey<Biome> key) {
        return VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME).getOrThrow(key);
    }
}
