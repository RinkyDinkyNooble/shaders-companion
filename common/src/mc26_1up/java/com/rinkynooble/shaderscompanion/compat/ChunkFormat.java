package com.rinkynooble.shaderscompanion.compat;

import com.mojang.serialization.Codec;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.PalettedContainerRO;

/** How the game stores a chunk: its containers' codecs, and bringing an older game's chunk up to date, in the words of Minecraft 26.1 and later. */
public final class ChunkFormat {
    private ChunkFormat() {
    }

    /** The codec vanilla's chunk serializer reads a section's block states with. */
    public static Codec<PalettedContainer<BlockState>> blockStates(RegistryAccess registries) {
        return PalettedContainerFactory.create(registries).blockStatesContainerCodec();
    }

    /** The codec vanilla's chunk serializer reads a section's biomes with. */
    public static Codec<PalettedContainerRO<Holder<Biome>>> biomes(RegistryAccess registries) {
        return PalettedContainerFactory.create(registries).biomeContainerCodec();
    }

    /** The biome of a section that has none saved. */
    public static Holder<Biome> defaultBiome(RegistryAccess registries) {
        return PalettedContainerFactory.create(registries).defaultBiome();
    }

    /** Whether a saved chunk is of this game's version (or a later one's). */
    public static boolean isCurrent(CompoundTag chunk) {
        return NbtUtils.getDataVersion(chunk) >= SharedConstants.getCurrentVersion().dataVersion().version();
    }

    /** A saved chunk of an older game brought up to this one, as the server does when it loads it. The tag is changed. */
    public static CompoundTag upgrade(ServerLevel level, CompoundTag chunk) {
        // As ChunkMap's own upgrade on load (private there): the data fixers with the level's dimension and generator as context
        OldLight light = OldLight.of(chunk);
        return light.into(level.getChunkSource().chunkMap.upgradeChunkTag(chunk, -1,
                ChunkMap.getChunkDataFixContextTag(level.dimension(), level.getChunkSource().getGenerator().getTypeNameForDataFixer()), SharedConstants.getCurrentVersion().dataVersion().version()));
    }
}
