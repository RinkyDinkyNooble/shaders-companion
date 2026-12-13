package com.rinkynooble.shaderscompanion.far;

import com.mojang.serialization.Lifecycle;
import java.util.List;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.MobSpawnSettings;

/** Registries with a few dry biomes in them, as a running world has them. */
final class TestBiomes {
    private TestBiomes() {
    }

    @SafeVarargs
    static RegistryAccess registries(ResourceKey<Biome>... keys) {
        MappedRegistry<Biome> biomes = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
        for (ResourceKey<Biome> key : keys) {
            Registry.register(biomes, key, new Biome.BiomeBuilder().hasPrecipitation(false).temperature(1).downfall(0)
                    .specialEffects(new BiomeSpecialEffects.Builder().fogColor(0).waterColor(0).waterFogColor(0).skyColor(0).build())
                    .mobSpawnSettings(MobSpawnSettings.EMPTY).generationSettings(BiomeGenerationSettings.EMPTY).build());
        }
        return new RegistryAccess.ImmutableRegistryAccess(List.of(biomes)).freeze();
    }
}
