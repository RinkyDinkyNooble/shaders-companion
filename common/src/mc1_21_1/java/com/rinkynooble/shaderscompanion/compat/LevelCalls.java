package com.rinkynooble.shaderscompanion.compat;

import com.mojang.serialization.JsonOps;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * What the shared code asks of a level, its registries, its chunks and its block states, on the client and on a
 * dedicated server, in the words of Minecraft 1.21.1. Ids are texts here, such as "minecraft:desert".
 */
public final class LevelCalls {
    private LevelCalls() {
    }

    // Ids and registries

    /**
     * The game's own object for an id; null when it isn't one. Its class has another name since 1.21.11, so shared code
     * passes it on without naming it.
     */
    public static ResourceLocation location(String id) {
        return ResourceLocation.tryParse(id);
    }

    /** An id with its namespace ("minecraft:" when it has none); null when it isn't one. */
    public static String fullId(String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? null : location.toString();
    }

    public static String id(ResourceKey<?> key) {
        return key.location().toString();
    }

    public static String dimension(Level level) {
        return id(level.dimension());
    }

    /** A biome's id; null for one that isn't registered. */
    public static String id(Holder<Biome> biome) {
        return biome.unwrapKey().map(LevelCalls::id).orElse(null);
    }

    /** A tag by its id (without the #); null when that isn't one. */
    public static <T> TagKey<T> tag(ResourceKey<? extends Registry<T>> registry, String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? null : TagKey.create(registry, location);
    }

    public static Registry<Biome> biomes(Level level) {
        return level.registryAccess().registryOrThrow(Registries.BIOME);
    }

    /** The biome of an id; null for one this world doesn't have. */
    public static Holder<Biome> biome(Level level, String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? null : biomes(level).getHolder(ResourceKey.create(Registries.BIOME, location)).orElse(null);
    }

    public static Set<String> biomeIds(Level level) {
        return biomes(level).keySet().stream().map(ResourceLocation::toString).collect(Collectors.toSet());
    }

    public static boolean hasTag(Level level, TagKey<Biome> tag) {
        return biomes(level).getTag(tag).isPresent();
    }

    /** Whether a biome has a tag; not while the world's tags aren't there yet. */
    public static boolean isIn(Holder<Biome> biome, TagKey<Biome> tag) {
        return biome.is(tag);
    }

    /** The blocks, for reading a block state out of its text. */
    public static HolderLookup<Block> blocks() {
        return BuiltInRegistries.BLOCK.asLookup();
    }

    /** How wet a biome is, 0 (a desert) to 1, out of what the server sends of it: not every loader lets one ask the biome. */
    public static float downfall(Biome biome) {
        return Biome.NETWORK_CODEC.encodeStart(JsonOps.INSTANCE, biome).result().map(sent -> sent.getAsJsonObject().get("downfall").getAsFloat()).orElse(0.5F);
    }

    /** What falls at a place of this biome while it rains. */
    public static Biome.Precipitation falls(Level level, Biome biome, BlockPos at) {
        return biome.getPrecipitationAt(at);
    }

    // Heights

    public static int lowestY(Level level) {
        return level.getMinBuildHeight();
    }

    /** The highest block there can be (the level ends above it). */
    public static int highestY(Level level) {
        return level.getMaxBuildHeight() - 1;
    }

    /** The section the lowest blocks are in. */
    public static int lowestSection(Level level) {
        return level.getMinSection();
    }

    // Chunks and block states

    /** Whether a chunk is generated to the end. */
    public static boolean isFull(ChunkAccess chunk) {
        return chunk.getPersistedStatus() == ChunkStatus.FULL;
    }

    /** Whether a saved chunk's status names one generated to the end. */
    public static boolean isFull(String savedStatus) {
        return ChunkStatus.byName(savedStatus) == ChunkStatus.FULL;
    }

    /** Whether the light engine has the light of a chunk: that arrives some time after its blocks. */
    public static boolean isLit(Level level, int chunkX, int chunkZ) {
        return level.getLightEngine().lightOnInSection(SectionPos.of(chunkX, 0, chunkZ));
    }

    /** Whether a block state is a full opaque block, asked without a world (a modded block that wants one throws). */
    public static boolean isSolid(BlockState state) {
        return state.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    /** Whether a block is grass, a fern, a flower, a sapling or a crop. */
    public static boolean isBush(BlockState state) {
        return state.getBlock() instanceof BushBlock;
    }

    // Names and the tags mods share

    /** What an id names in a registry; null for nothing there. One that isn't an id throws. */
    public static <T> T named(Registry<T> registry, String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        if (location == null) {
            throw new IllegalArgumentException("letters an id can't have");
        }
        return registry.getOptional(location).orElse(null);
    }

    /**
     * The namespaces of the tags mods share with each other (ingots/iron, storage_blocks/iron ...). Both loaders agreed on
     * c in 1.21; some mods still add to Forge's older ones too.
     */
    public static final List<String> TAG_NAMESPACES = List.of("c", "forge");
    /** The tag every glass block is in, for examples players read. */
    public static final String GLASS_TAG = "c:glass_blocks";
}
