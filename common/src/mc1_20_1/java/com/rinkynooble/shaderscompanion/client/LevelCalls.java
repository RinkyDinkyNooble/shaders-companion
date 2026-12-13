package com.rinkynooble.shaderscompanion.client;

import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * What the shared code asks of the level, its biomes and the camera, in Minecraft up to 1.21.1's words (later versions
 * name ids, registries, heights and the camera's values differently, and ask for more). Ids are texts here, "minecraft:desert".
 */
final class LevelCalls {
    private LevelCalls() {
    }

    /** An id with its namespace ("minecraft:" when it has none); null when it isn't one. */
    static String fullId(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? null : location.toString();
    }

    static String id(ResourceKey<?> key) {
        return key.location().toString();
    }

    static String dimension(Level level) {
        return id(level.dimension());
    }

    /** The dimensions the world the player is in has, as the server names them. */
    static Set<String> dimensions() {
        return Minecraft.getInstance().getConnection().levels().stream().map(LevelCalls::id).collect(Collectors.toSet());
    }

    /** A biome's id; null for one that isn't registered. */
    static String id(Holder<Biome> biome) {
        return biome.unwrapKey().map(LevelCalls::id).orElse(null);
    }

    /** A biome tag by its id (without the #). */
    static TagKey<Biome> biomeTag(String id) {
        return TagKey.create(Registries.BIOME, ResourceLocation.tryParse(id));
    }

    /** The biome of an id; null for one this world doesn't have. */
    static Holder<Biome> biome(Level level, String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? null : biomes(level).getHolder(ResourceKey.create(Registries.BIOME, location)).orElse(null);
    }

    static Set<String> biomeIds(Level level) {
        return biomes(level).keySet().stream().map(ResourceLocation::toString).collect(Collectors.toSet());
    }

    static boolean hasTag(Level level, TagKey<Biome> tag) {
        return biomes(level).getTag(tag).isPresent();
    }

    /** How wet a biome is, 0 (a desert) to 1, as mods left it. */
    static float downfall(Biome biome) {
        return biome.getModifiedClimateSettings().downfall();
    }

    private static Registry<Biome> biomes(Level level) {
        return level.registryAccess().registryOrThrow(Registries.BIOME);
    }
}
