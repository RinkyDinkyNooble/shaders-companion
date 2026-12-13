package com.rinkynooble.shaderscompanion.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.TestGame;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The climate map's tiles in multiplayer: what is known of the land, and where it isn't known. */
class CloudCoverTest {
    @TempDir
    Path folder;
    private final JsonSettings<CloudConfig> settings = new JsonSettings<>("clouds", 2, CloudConfig::read);
    private final CloudCover cover = new CloudCover(null);
    private Holder<Biome> desert;
    private Holder<Biome> jungle;
    private int setups;

    @BeforeEach
    void biomes() {
        TestGame.start();
        HolderLookup<Biome> biomes = VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME);
        this.desert = biomes.getOrThrow(Biomes.DESERT);
        this.jungle = biomes.getOrThrow(Biomes.JUNGLE);
    }

    /** Settings that blend over so many cells of the grid, with fixed covers: the desert 0.08, the jungle 0.6, elsewhere 0.35. */
    private CloudCover.Setup setup(int cell, int kernel) throws IOException {
        CloudConfig config = SettingsText.read(this.settings, this.folder,
                "{ \"dimensions\": { \"overworld\": { \"biomes\": [ { \"match\": \"jungle\", \"coverage\": 0.6, \"storm\": 0 }, \"built-in\" ] } } }");
        float[] weights = new float[kernel + 1];
        java.util.Arrays.fill(weights, 1.0F / (2 * kernel + 1));
        return new CloudCover.Setup(++this.setups, config.dimensions().of("minecraft:overworld"), 200, cell, kernel, weights);
    }

    private void fill(int cell, int blocks, Holder<Biome> biome) {
        for (int z = -blocks / cell; z < blocks / cell; z++) {
            for (int x = -blocks / cell; x < blocks / cell; x++) {
                this.cover.take(new CloudCover.Sample(cell, x, z, biome));
            }
        }
    }

    private float coverage(int tileX, int tileZ) {
        byte[] tile = this.cover.tile(tileX, tileZ, 0.0F);
        return (tile[(8 * 16 + 8) * 4] & 255) / 255.0F;
    }

    @Test
    void knownLandHasItsBiomesAndTheRestTheDefault() throws IOException {
        this.cover.prepare(this.setup(128, 1));
        this.fill(128, 2048, this.desert);
        assertEquals(0.08F, this.coverage(0, 0), 0.01F);
        assertEquals(0.35F, this.coverage(10, 0), 0.01F);
        assertArrayEquals(CloudCover.defaultTexel(this.settings.get().dimensions().of("minecraft:overworld")), java.util.Arrays.copyOf(this.cover.tile(10, 0, 0.0F), 4));
    }

    @Test
    void aSampleTellsWhetherATileWasMadeWithoutIt() throws IOException {
        this.cover.prepare(this.setup(128, 1));
        assertFalse(this.cover.take(new CloudCover.Sample(128, 1, 1, this.desert)), "no tile was made yet");
        this.cover.tile(0, 0, 0.0F);
        assertTrue(this.cover.take(new CloudCover.Sample(128, 2, 2, this.desert)));
        assertFalse(this.cover.take(new CloudCover.Sample(128, 2, 2, this.desert)), "known already");
        assertTrue(this.cover.take(new CloudCover.Sample(128, 2, 2, this.jungle)));
        assertFalse(this.cover.take(new CloudCover.Sample(64, 3, 3, this.jungle)), "of another grid");
    }

    @Test
    void otherSettingsKeepTheBiomesKnownOnAnyGrid() throws IOException {
        this.cover.prepare(this.setup(128, 3));
        this.fill(128, 1024, this.jungle);
        for (int cell : new int[]{128, 32, 64, 128}) {
            this.cover.prepare(this.setup(cell, 2));
            assertEquals(0.6F, this.coverage(0, 0), 0.01F, "cells of " + cell);
            assertEquals(0.6F, this.coverage(-1, -1), 0.01F, "cells of " + cell);
            assertEquals(0.35F, this.coverage(8, 8), 0.01F, "cells of " + cell);
        }
    }
}
