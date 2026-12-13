package com.rinkynooble.shaderscompanion.far;

import com.mojang.serialization.Codec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;

/**
 * Reads the sections out of a saved chunk's tag, for the chunks of one dimension ({@link SavedChunks}). Thread-safe: the
 * codecs and registries are frozen.
 */
final class ChunkDecoder {
    /**
     * What Starlight writes into a chunk it has lit: a version of its own. It saves {@code isLightOn} as false then, so
     * that a game without Starlight lights the chunk again.
     */
    private static final String STARLIGHT_LIT = "starlight.light_version";
    /** What Starlight writes into every section it keeps sky light for, with the array or without one (then it is 0 throughout). */
    private static final String STARLIGHT_SKY = "starlight.skylight_state";

    private final int minSection;
    private final int sectionCount;
    private final boolean hasSky;
    private final Codec<PalettedContainer<BlockState>> blockCodec;
    private final Codec<PalettedContainerRO<Holder<Biome>>> biomeCodec;
    private final Holder<Biome> plains;

    ChunkDecoder(int minSection, int sectionCount, boolean hasSky, Registry<Biome> biomes) {
        this.minSection = minSection;
        this.sectionCount = sectionCount;
        this.hasSky = hasSky;
        blockCodec = PalettedContainer.codecRW(Block.BLOCK_STATE_REGISTRY, BlockState.CODEC, PalettedContainer.Strategy.SECTION_STATES, Blocks.AIR.defaultBlockState());
        plains = biomes.getHolderOrThrow(Biomes.PLAINS);
        biomeCodec = PalettedContainer.codecRO(biomes.asHolderIdMap(), biomes.holderByNameCodec(), PalettedContainer.Strategy.SECTION_BIOMES, plains);
    }

    /** Whether a saved chunk (brought up to the game's version) is complete and lit, by the game or by Starlight. */
    static SavedChunks.Status check(CompoundTag chunk) {
        if (ChunkStatus.byName(chunk.getString("Status")) != ChunkStatus.FULL) {
            return SavedChunks.Status.NOT_FULL;
        }
        return chunk.getBoolean("isLightOn") || chunk.contains(STARLIGHT_LIT, Tag.TAG_INT) ? SavedChunks.Status.COMPLETE : SavedChunks.Status.NOT_LIT;
    }

    /**
     * The sections of a saved chunk, decoded as vanilla's {@code ChunkSerializer.read} does: the block states and biomes
     * with the same codecs (a section without states is air, without biomes the fallback, plains), the {@code BlockLight}
     * and {@code SkyLight} arrays. A section without a sky array is dark where the light engine keeps light for it: the
     * game saves every array but the ones that are 0 throughout. Elsewhere it has the sky light from above, as the light
     * engine reads it and as {@link CapturedSection#capture} copies it: the bottom row of the first section above that
     * has light kept for it (the chunk keeps one above the top), or 15. Sections that fail to decode are left out and
     * counted in {@code errors[0]}.
     */
    List<CapturedSection> decode(CompoundTag chunk, int chunkX, int chunkZ, int generation, int[] errors) {
        CompoundTag[] byY = sectionsByHeight(chunk);
        // Each section's blocks (null: only air), and by byY's index which sections the light engine keeps light for:
        // those within a section of one with blocks, and those Starlight says so of
        List<PalettedContainer<BlockState>> blocks = new ArrayList<>(sectionCount);
        boolean[] failed = new boolean[sectionCount];
        boolean[] lightKept = new boolean[byY.length];
        for (int index = 0; index < sectionCount; index++) {
            CompoundTag tag = byY[index + 1];
            PalettedContainer<BlockState> states = null;
            if (tag != null && tag.contains("block_states", Tag.TAG_COMPOUND)) {
                states = read(blockCodec, tag.getCompound("block_states"), errors);
                failed[index] = states == null;
                if (states != null && !states.maybeHas(state -> !state.isAir())) {
                    states = null;
                }
            }
            blocks.add(states);
            if (states != null || failed[index]) {
                Arrays.fill(lightKept, index, index + 3, true);
            }
        }
        for (int at = 0; at < byY.length; at++) {
            lightKept[at] |= byY[at] != null && byY[at].contains(STARLIGHT_SKY, Tag.TAG_INT);
        }
        List<CapturedSection> out = new ArrayList<>(sectionCount);
        for (int index = 0; index < sectionCount; index++) {
            if (!failed[index]) {
                try {
                    out.add(section(byY, lightKept, index, blocks.get(index), chunkX, chunkZ, generation, errors));
                } catch (RuntimeException e) {
                    // Its biomes point past their palette, say: that costs this section, not the chunk
                    errors[0]++;
                }
            }
        }
        return out;
    }

    /** The chunk's section tags from one below the bottom to one above the top (the light engine's range), null where there is none. */
    private CompoundTag[] sectionsByHeight(CompoundTag chunk) {
        ListTag list = chunk.getList("sections", Tag.TAG_COMPOUND);
        CompoundTag[] byY = new CompoundTag[sectionCount + 2];
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            int at = tag.getByte("Y") - minSection + 1;
            if (at >= 0 && at < byY.length) {
                byY[at] = tag;
            }
        }
        return byY;
    }

    /** What a codec makes of a tag (as much as it can: a block no mod has any more is air), or null; either kind of trouble is counted. */
    private static <T> T read(Codec<T> codec, CompoundTag tag, int[] errors) {
        return codec.parse(NbtOps.INSTANCE, tag).resultOrPartial(message -> errors[0]++).orElse(null);
    }

    private CapturedSection section(CompoundTag[] byY, boolean[] lightKept, int index, PalettedContainer<BlockState> blocks, int chunkX, int chunkZ, int generation,
                                    int[] errors) {
        CompoundTag tag = byY[index + 1];
        PalettedContainerRO<Holder<Biome>> biomes = tag != null && tag.contains("biomes", Tag.TAG_COMPOUND) ? read(biomeCodec, tag.getCompound("biomes"), errors) : null;
        DataLayer sky = null;
        byte[] column = null;
        int uniform = 0;
        if (hasSky) {
            sky = savedLayer(tag, "SkyLight");
            if (sky == null && !lightKept[index + 1]) {
                uniform = 15;
                for (int above = index + 2; above < byY.length; above++) {
                    DataLayer layer = savedLayer(byY[above], "SkyLight");
                    if (layer != null) {
                        column = CapturedSection.bottomRow(layer);
                        break;
                    }
                    if (lightKept[above]) {
                        uniform = 0;
                        break;
                    }
                }
            }
        }
        return new CapturedSection(generation, chunkX, minSection + index, chunkZ, blocks, null, null, CapturedSection.biomesOf(biomes, plains),
                savedLayer(tag, "BlockLight"), sky, column, uniform, false);
    }

    /** A saved light array (read only: it is the server's own tag's array), or null. */
    private static DataLayer savedLayer(CompoundTag section, String name) {
        if (section == null || !section.contains(name, Tag.TAG_BYTE_ARRAY)) {
            return null;
        }
        byte[] data = section.getByteArray(name);
        return data.length == DataLayer.SIZE ? new DataLayer(data) : null;
    }
}
