package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.util.Arrays;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;

/**
 * A captured section in the store's terms: a state id, the light and (per 4 x 4 x 4 voxels) a biome id, in vanilla's
 * index order (x fastest, then z, then y), and their hash. The blocks the config leaves out (farHiddenBlocks) become
 * air. One per store, filled anew for each section, on its worker thread.
 */
final class SectionReader {
    final int[] ids = new int[4096];
    /** Sky light in the high nibble, block light in the low one. */
    final byte[] light = new byte[4096];
    final short[] biomes = new short[64];
    /** Voxels made air because the config leaves their block out, over every section read. */
    long hiddenByConfig;

    private final StateIds stateIds;
    private final BiomeIds biomeIds;
    private final FarBlockFilter filter;
    /** Per state id, whether the config leaves its block out: worked out once per state. */
    private boolean[] filtered = new boolean[64];
    private int filteredKnown;
    /** The section's voxels whose block the config leaves out. */
    private final int[] hiddenAt = new int[4096];

    SectionReader(StateIds stateIds, BiomeIds biomeIds, FarBlockFilter filter) {
        this.stateIds = stateIds;
        this.biomeIds = biomeIds;
        this.filter = filter;
    }

    /** Reads a section. Throws what its containers throw when they hold something broken; nothing of it is used then. */
    void read(CapturedSection section) {
        int hidden = readStates(section);
        readLight(section);
        if (hidden > 0) {
            lightHidden(hidden);
            hiddenByConfig += hidden;
        }
        for (int i = 0; i < 64; i++) {
            @SuppressWarnings("unchecked")
            Holder<Biome> biome = (Holder<Biome>) section.biomes[i];
            biomes[i] = (short) biomeIds.id(biome);
        }
    }

    /** The state ids; returns how many voxels the config leaves out ({@link #hiddenAt}). */
    private int readStates(CapturedSection section) {
        if (!section.hasBlocks()) {
            Arrays.fill(ids, StateIds.AIR);
            return 0;
        }
        int hidden = 0;
        BlockState last = null;
        int lastId = 0;
        boolean lastHidden = false;
        for (int i = 0; i < 4096; i++) {
            BlockState state = section.state(i);
            if (state != last) {
                last = state;
                lastId = stateIds.id(state);
                lastHidden = filters(lastId);
            }
            if (lastHidden) {
                hiddenAt[hidden++] = i;
                ids[i] = StateIds.AIR;
            } else {
                ids[i] = lastId;
            }
        }
        return hidden;
    }

    private boolean filters(int id) {
        if (filter.isEmpty()) {
            return false;
        }
        if (id >= filteredKnown) {
            int size = stateIds.size();
            if (filtered.length < size) {
                filtered = Arrays.copyOf(filtered, Math.max(size, filtered.length * 2));
            }
            for (int i = filteredKnown; i < size; i++) {
                filtered[i] = filter.hides(stateIds.state(i));
            }
            filteredKnown = size;
        }
        return filtered[id];
    }

    private void readLight(CapturedSection section) {
        DataLayer block = section.blockLight;
        byte[] blockData = block == null || block.isDefinitelyHomogenous() ? null : block.getData();
        int blockUniform = block == null ? 0 : block.get(0, 0, 0);
        DataLayer sky = section.skyLight;
        byte[] skyData = sky == null || sky.isDefinitelyHomogenous() ? null : sky.getData();
        for (int i = 0; i < 4096; i++) {
            // DataLayer's nibble order: index y << 8 | z << 4 | x, the low nibble first
            int shift = (i & 1) << 2;
            int b = blockData == null ? blockUniform : blockData[i >> 1] >> shift & 15;
            int s;
            if (skyData != null) {
                s = skyData[i >> 1] >> shift & 15;
            } else if (sky != null) {
                s = sky.get(0, 0, 0);
            } else {
                s = section.skyColumn != null ? section.skyColumn[i & 255] : section.skyUniform;
            }
            light[i] = (byte) (s << 4 | b);
        }
    }

    /**
     * The light of voxels the config turned into air: the brightest of their six neighbours in the section, sky and block
     * light apart (inside the block they were it was dark, which would draw them as dark air: closed, stone-coloured, or
     * black faces around them). Twice, so a voxel next to another left-out one is lit too.
     */
    private void lightHidden(int count) {
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < count; k++) {
                int i = hiddenAt[k];
                int x = i & 15;
                int z = i >> 4 & 15;
                int y = i >> 8;
                int best = light[i] & 0xFF;
                best = x > 0 ? brighter(best, i - 1) : best;
                best = x < 15 ? brighter(best, i + 1) : best;
                best = z > 0 ? brighter(best, i - 16) : best;
                best = z < 15 ? brighter(best, i + 16) : best;
                best = y > 0 ? brighter(best, i - 256) : best;
                best = y < 15 ? brighter(best, i + 256) : best;
                light[i] = (byte) best;
            }
        }
    }

    private int brighter(int best, int at) {
        int other = light[at] & 0xFF;
        return Math.max(best & 0xF0, other & 0xF0) | Math.max(best & 15, other & 15);
    }

    /** Whether every voxel has the same state and light. */
    boolean uniform() {
        for (int i = 1; i < 4096; i++) {
            if (ids[i] != ids[0] || light[i] != light[0]) {
                return false;
            }
        }
        return true;
    }

    /** A 64-bit hash of what was read; never 0, which means "none stored", nor {@link FarNodes#STALE}. */
    long hash() {
        long h = 0x9E3779B97F4A7C15L;
        for (int i = 0; i < 4096; i++) {
            h = (h ^ ids[i]) * 0xFF51AFD7ED558CCDL;
            h ^= h >>> 32;
        }
        for (int i = 0; i < 4096; i += 8) {
            long v = 0;
            for (int j = 0; j < 8; j++) {
                v = v << 8 | (light[i + j] & 0xFF);
            }
            h = (h ^ v) * 0xC4CEB9FE1A85EC53L;
            h ^= h >>> 29;
        }
        for (int i = 0; i < 64; i++) {
            h = (h ^ biomes[i]) * 0xFF51AFD7ED558CCDL;
            h ^= h >>> 32;
        }
        return h == 0 || h == FarNodes.STALE ? 2 : h;
    }
}
