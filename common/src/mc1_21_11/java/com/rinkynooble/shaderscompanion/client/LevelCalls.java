package com.rinkynooble.shaderscompanion.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.serialization.JsonOps;
import java.io.File;
import java.io.IOException;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;

/**
 * What the shared code asks of the level, its biomes, the camera and the game's pictures, in the words of Minecraft 1.21.11.
 * Ids are texts here, such as "minecraft:desert".
 */
final class LevelCalls {
    private LevelCalls() {
    }

    // Ids, dimensions and biomes

    /** An id with its namespace ("minecraft:" when it has none); null when it isn't one. */
    static String fullId(String id) {
        Identifier location = Identifier.tryParse(id);
        return location == null ? null : location.toString();
    }

    static String id(ResourceKey<?> key) {
        return key.identifier().toString();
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
        return TagKey.create(Registries.BIOME, Identifier.tryParse(id));
    }

    /** The biome of an id; null for one this world doesn't have. */
    static Holder<Biome> biome(Level level, String id) {
        Identifier location = Identifier.tryParse(id);
        return location == null ? null : biomes(level).get(ResourceKey.create(Registries.BIOME, location)).orElse(null);
    }

    static Set<String> biomeIds(Level level) {
        return biomes(level).keySet().stream().map(Identifier::toString).collect(Collectors.toSet());
    }

    static boolean hasTag(Level level, TagKey<Biome> tag) {
        return biomes(level).get(tag).isPresent();
    }

    private static Registry<Biome> biomes(Level level) {
        return level.registryAccess().lookupOrThrow(Registries.BIOME);
    }

    /** How wet a biome is, 0 (a desert) to 1, out of what the server sends of it: not every loader lets one ask the biome. */
    static float downfall(Biome biome) {
        return Biome.NETWORK_CODEC.encodeStart(JsonOps.INSTANCE, biome).result().map(sent -> sent.getAsJsonObject().get("downfall").getAsFloat()).orElse(0.5F);
    }

    // The level

    /** What falls at a place of this biome while it rains. */
    static Biome.Precipitation falls(Level level, Biome biome, BlockPos at) {
        return biome.getPrecipitationAt(at, level.getSeaLevel());
    }

    static int lowestY(Level level) {
        return level.getMinY();
    }

    static int highestY(Level level) {
        return level.getMaxY();
    }

    /** The time of day from 0 to 1: 0 noon, 0.25 sunset, 0.5 midnight, 0.75 sunrise. */
    static float timeOfDay(ClientLevel level, float partialTick) {
        return Frame.sunAngle() / Mth.TWO_PI;
    }

    // The camera

    static Camera camera() {
        return Minecraft.getInstance().gameRenderer.getMainCamera();
    }

    static Vec3 position(Camera camera) {
        return camera.position();
    }

    static BlockPos block(Camera camera) {
        return camera.blockPosition();
    }

    /** Whom the camera looks through or after. */
    static Entity entity(Camera camera) {
        return camera.entity();
    }

    /** Which way it looks, in degrees, as Minecraft's yaw. */
    static float yaw(Camera camera) {
        return camera.yRot();
    }

    // Pictures

    /** Writes a picture of ABGR pixels, row after row, as PNG. */
    static void savePicture(int[] pixels, int width, File file) throws IOException {
        try (NativeImage image = new NativeImage(width, pixels.length / width, false)) {
            for (int i = 0; i < pixels.length; i++) {
                image.setPixelABGR(i % width, i / width, pixels[i]);
            }
            image.writeToFile(file);
        }
    }
}
