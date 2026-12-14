package com.rinkynooble.shaderscompanion.client.fog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.settings.SettingsText;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Where rain and snow fall on the fog's ground map: soft borders, and what land nobody has seen is taken for. */
class RainMapTest {
    private static final int SNOW = 1;
    private static final int COVER = 2;

    @TempDir
    Path folder;
    private FogLand land;
    private final FogMap map = new FogMap();

    @BeforeEach
    void land() throws IOException {
        FogConfig.Profile profile = SettingsText.read(new JsonSettings<>("fog", 3, FogConfig::read), this.folder, "").dimensions().of("minecraft:overworld");
        this.land = new FogLand(null, profile, new FogPlaces(profile.styles(), null));
        Arrays.fill(this.land.ground, 70.0F);
    }

    private interface Falls {
        byte at(int x, int z);
    }

    /** Only the land up to this many chunks from the middle is known. */
    private void know(int radius, Falls falls) {
        Arrays.fill(this.land.chunk, Long.MIN_VALUE);
        for (int z = -radius; z <= radius; z++) {
            for (int x = -radius; x <= radius; x++) {
                int cell = FogLand.cell(x, z);
                this.land.chunk[cell] = FogLand.key(x, z);
                this.land.falls[cell] = falls.at(x, z);
            }
        }
    }

    /** Dry in the west, rain in the east, snow in its south. */
    private static byte threeCountries(int x, int z) {
        return x < 0 ? FogLand.FALLS_NOTHING : z > 40 ? FogLand.FALLS_SNOW : FogLand.FALLS_RAIN;
    }

    private FogMap.Made make(byte atCamera, boolean ease) {
        FogLand.Climate climate = new FogLand.Climate(0, 1.0F, new float[]{1.0F, 1.0F, 1.0F}, 0.5F);
        return this.map.make(this.land, new FogLand.Look(1.0F, 1, List.of(climate), climate), 0, 0, atCamera, ease);
    }

    private double falls(int x, int z, int value) {
        return this.map.valuesAt(x, z)[FogMap.FALLS + value];
    }

    /** How many blocks a value takes from a tenth to nine tenths across the border at x 0. */
    private double borderWidth(int value) {
        double from = 0;
        double to = 0;
        double last = -1;
        for (int x = -90; x < 90; x++) {
            double a = this.falls(x, 0, value);
            double b = this.falls(x + 1, 0, value);
            assertTrue(a >= last - 1e-3, "it rises all the way, not at " + x);
            last = a;
            from = a < 0.1 && b >= 0.1 ? x + (0.1 - a) / (b - a) : from;
            to = a < 0.9 && b >= 0.9 ? x + (0.9 - a) / (b - a) : to;
        }
        return (to - from) * 16;
    }

    @Test
    void bordersAreSoftAndWiderForTheClouds() {
        this.know(100, RainMapTest::threeCountries);
        this.make(FogLand.FALLS_NOTHING, false);
        assertEquals(0, this.falls(-40, 0, 0), 1e-3);
        assertEquals(1, this.falls(40, 0, 0), 1e-3);
        assertEquals(0, this.falls(40, 0, SNOW), 1e-3);
        assertEquals(1, this.falls(40, 80, SNOW), 1e-3);
        double rain = this.borderWidth(0);
        assertTrue(rain > 60 && rain < 120, rain + " blocks");
        double cover = this.borderWidth(COVER);
        assertTrue(cover > 220 && cover < 520, cover + " blocks");
        this.assertShares();
    }

    @Test
    void unknownLandIsLikeItsNeighbourThenLikeTheMean() {
        this.know(100, RainMapTest::threeCountries);
        this.make(FogLand.FALLS_NOTHING, false);
        double wet = 101 / 201.0;
        assertEquals(1, this.falls(110, 0, 0), 1e-3);
        assertEquals(0, this.falls(-110, 0, 0), 1e-3);
        assertEquals(0.5 + wet / 2, this.falls(124, 0, 0), 0.031);
        assertEquals(wet, this.falls(200, 0, 0), 1e-3);
        assertEquals(wet, this.falls(-200, 0, 0), 1e-3);
        assertEquals(wet * 60 / 201.0, this.falls(180, 180, SNOW), 1e-3);
    }

    /** On a server without the mod only the loaded chunks are known: a dry corner of them says nothing of the land far off. */
    @Test
    void aPatchAtTheLoadedEdgeDoesNotDecideForTheLandBehindIt() {
        this.know(9, (x, z) -> x >= 7 && z >= 7 ? FogLand.FALLS_NOTHING : x == -9 && z == -9 ? FogLand.FALLS_SNOW : FogLand.FALLS_RAIN);
        this.make(FogLand.FALLS_RAIN, false);
        double mean = 352 / 361.0;
        assertTrue(this.falls(14, 14, 0) < 0.2);
        for (int at = 49; at < 250; at += 10) {
            assertEquals(mean, this.falls(at, at, 0), 1e-3);
            assertEquals(1 / 361.0, this.falls(-at, -at, SNOW), 1e-3);
        }
        this.assertShares();
    }

    @Test
    void withLittleOrNothingKnownTheCameraDecides() {
        this.know(1, (x, z) -> FogLand.FALLS_NOTHING);
        this.make(FogLand.FALLS_RAIN, false);
        assertTrue(this.falls(100, 0, 0) > 0.95);
        Arrays.fill(this.land.chunk, Long.MIN_VALUE);
        this.make(FogLand.FALLS_RAIN, false);
        assertEquals(1, this.falls(5, 5, 0), 1e-3);
    }

    @Test
    void landThatChangesIsEasedIn() {
        this.know(100, RainMapTest::threeCountries);
        this.make(FogLand.FALLS_NOTHING, false);
        Arrays.fill(this.land.falls, FogLand.FALLS_NOTHING);
        this.make(FogLand.FALLS_NOTHING, true);
        double first = this.falls(40, 0, 0);
        assertTrue(first > 0.5 && first < 0.7, "a part of the way: " + first);
        for (int i = 0; i < 12; i++) {
            this.make(FogLand.FALLS_NOTHING, true);
        }
        assertEquals(0, this.falls(40, 0, 0), 0.011);
    }

    /** Only the pieces told are uploaded, so a change outside them would never be seen. */
    @Test
    void everyChangeIsInAPieceThatIsUploaded() {
        this.know(100, RainMapTest::threeCountries);
        this.make(FogLand.FALLS_NOTHING, false);
        assertEquals(0, pieces(this.make(FogLand.FALLS_NOTHING, true)));
        short[] before = this.map.texels.clone();
        this.land.water[FogLand.cell(40, 16)] = 1.0F;
        FogMap.Made lake = this.make(FogLand.FALLS_NOTHING, true);
        assertTrue(pieces(lake) >= 1 && pieces(lake) <= 2, pieces(lake) + " pieces");
        int size = FogLand.SIZE;
        for (int i = 0; i < before.length; i++) {
            int slice = i / 4 / size / size;
            int piece = i / 4 / size % size / FogMap.ROWS;
            assertTrue(before[i] == this.map.texels[i] || (lake.changed()[piece] >> slice & 1) != 0);
        }
        assertEquals(FogMap.SLICES * size / FogMap.ROWS, pieces(this.make(FogLand.FALLS_NOTHING, false)));
    }

    private static int pieces(FogMap.Made made) {
        return Arrays.stream(made.changed()).map(Integer::bitCount).sum();
    }

    /** Every share from 0 to 1, and no more snow than falls. */
    private void assertShares() {
        for (int z = -250; z < 250; z += 3) {
            for (int x = -250; x < 250; x += 3) {
                double wet = this.falls(x, z, 0);
                assertTrue(wet >= 0 && wet <= 1 && this.falls(x, z, COVER) >= 0 && this.falls(x, z, COVER) <= 1);
                assertTrue(this.falls(x, z, SNOW) >= 0 && this.falls(x, z, SNOW) <= wet);
            }
        }
    }
}
