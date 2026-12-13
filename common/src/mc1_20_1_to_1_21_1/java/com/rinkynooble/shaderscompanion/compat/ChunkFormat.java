package com.rinkynooble.shaderscompanion.compat;

import com.mojang.serialization.Codec;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.storage.ChunkStorage;

/** How the game stores a chunk: its containers' codecs, and bringing an older game's chunk up to date, in the words of Minecraft 1.20.1 to 1.21.1. */
public final class ChunkFormat {
    private ChunkFormat() {
    }

    /** The codec vanilla's chunk serializer reads a section's block states with. */
    public static Codec<PalettedContainer<BlockState>> blockStates(RegistryAccess registries) {
        return PalettedContainer.codecRW(Block.BLOCK_STATE_REGISTRY, BlockState.CODEC, PalettedContainer.Strategy.SECTION_STATES, Blocks.AIR.defaultBlockState());
    }

    /** The codec vanilla's chunk serializer reads a section's biomes with. */
    public static Codec<PalettedContainerRO<Holder<Biome>>> biomes(RegistryAccess registries) {
        Registry<Biome> biomes = registries.registryOrThrow(Registries.BIOME);
        return PalettedContainer.codecRO(biomes.asHolderIdMap(), biomes.holderByNameCodec(), PalettedContainer.Strategy.SECTION_BIOMES, defaultBiome(registries));
    }

    /** The biome of a section that has none saved. */
    public static Holder<Biome> defaultBiome(RegistryAccess registries) {
        return registries.registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS);
    }

    /** Whether a saved chunk is of this game's version (or a later one's). */
    public static boolean isCurrent(CompoundTag chunk) {
        return ChunkStorage.getVersion(chunk) >= SharedConstants.getCurrentVersion().getDataVersion().getVersion();
    }

    /** A saved chunk of an older game brought up to this one, as the server does when it loads it. The tag is changed. */
    public static CompoundTag upgrade(ServerLevel level, CompoundTag chunk) {
        return level.getChunkSource().chunkMap.upgradeChunkTag(level.dimension(), () -> level.getServer().overworld().getDataStorage(), chunk,
                level.getChunkSource().getGenerator().getTypeNameForDataFixer());
    }
}
