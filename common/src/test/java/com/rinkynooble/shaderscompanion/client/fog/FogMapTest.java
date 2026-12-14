package com.rinkynooble.shaderscompanion.client.fog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.settings.SettingsText;
import com.rinkynooble.shaderscompanion.config.JsonSettings;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The fog's ground map worked out from made-up land: a damp country (style 0) and a dry one (style 1) east of x 0. */
class FogMapTest {
    private static final float[] WHITE = {1.0F, 1.0F, 1.0F};
    private static final int WETLAND = 1;
    private static final int DESERT = 2;

    @TempDir
    Path folder;
    private FogLand land;
    private final FogMap map = new FogMap();
    private FogLand.Look look = look(0, 1);

    @BeforeEach
    void land() throws IOException {
        FogConfig config = SettingsText.read(new JsonSettings<>("fog", 3, FogConfig::read), this.folder, "");
        FogConfig.Profile profile = config.dimensions().of("minecraft:overworld");
        this.land = new FogLand(null, profile, new FogPlaces(profile.styles(), null));
        for (int z = -60; z < 60; z++) {
            for (int x = -60; x < 60; x++) {
                // A valley 24 blocks deep along z = -30
                this.put(x, z, Math.abs(z + 30) < 4 ? 64.0F : 88.0F);
            }
        }
    }

    private static FogLand.Look look(int wetland, int desert) {
        FogLand.Climate unknown = new FogLand.Climate(wetland, 1.0F, WHITE, 0.5F);
        return new FogLand.Look(1.0F, 3, List.of(unknown, new FogLand.Climate(wetland, 1.0F, WHITE, 0.8F), new FogLand.Climate(desert, 2.0F, WHITE, 0.0F)), unknown);
    }

    private void put(int x, int z, float ground) {
        int cell = FogLand.cell(x, z);
        this.land.chunk[cell] = FogLand.key(x, z);
        this.land.ground[cell] = ground;
        this.land.biome[cell] = (short) (x < 0 ? WETLAND : DESERT);
        this.land.falls[cell] = x < 0 ? FogLand.FALLS_RAIN : FogLand.FALLS_NOTHING;
    }

    private FogMap.Made make(boolean ease) {
        return this.map.make(this.land, this.look, 0, 0, FogLand.FALLS_RAIN, ease);
    }

    @Test
    void valleysCollectFogAndDryLandDoesNot() {
        assertTrue(this.make(false).settled());
        float[] plain = this.map.valuesAt(-30, 20);
        float[] valley = this.map.valuesAt(-30, -30);
        assertEquals(88.0F, plain[1], 0.5F);
        assertTrue(valley[2] > 2.0F * plain[2], valley[2] + " in the valley, " + plain[2] + " on the plain");
        assertEquals(0.0F, this.map.valuesAt(30, -30)[2], 0.01F);
    }

    @Test
    void stylesAndRainFollowTheBiomesAndBlendBetween() {
        this.make(false);
        float[] west = this.map.valuesAt(-30, 20);
        float[] east = this.map.valuesAt(30, 20);
        float[] border = this.map.valuesAt(0, 20);
        assertEquals("1.0 0.0", west[FogMap.STYLES] + " " + west[FogMap.STYLES + 1]);
        assertEquals(2.0F, east[FogMap.STYLES + 1], 0.01F);
        assertTrue(border[FogMap.STYLES] > 0.2F && border[FogMap.STYLES] < 0.8F);
        assertEquals(1.0F, west[FogMap.FALLS], 0.01F);
        assertEquals(0.0F, east[FogMap.FALLS], 0.01F);
        assertEquals(1.0F, this.map.valuesAt(200, 200)[FogMap.STYLES], "land nobody knows has the dimension's");
    }

    /** The settings change while a map waits to be made with the ones before, and the next chunk read has a new biome. */
    @Test
    void aBiomeMetAfterTheSettingsChangedCountsAsUnknown() {
        this.land.biome[FogLand.cell(30, 20)] = 3;
        this.make(false);
        float[] there = this.map.valuesAt(30, 20);
        assertEquals(88.0F, there[1], 0.5F, "its land is known");
        assertTrue(there[FogMap.STYLES] > 0.0F, "a part has the unknown's style");
    }

    @Test
    void otherSettingsAreEasedIn() {
        this.make(false);
        // The dry country takes the third style
        this.look = look(0, 2);
        assertFalse(this.make(true).settled());
        float[] east = this.map.valuesAt(30, 20);
        assertTrue(east[FogMap.STYLES + 1] > 0.5F && east[FogMap.STYLES + 2] > 0.5F, "both a part of the way");
        assertEquals(1.0F, this.map.valuesAt(-30, 20)[FogMap.STYLES], 0.01F, "the damp one is as it was");
        int maps = 1;
        while (!this.make(true).settled()) {
            assertTrue(++maps < 30);
        }
        east = this.map.valuesAt(30, 20);
        assertEquals(0.0F, east[FogMap.STYLES + 1], 0.011F);
        assertEquals(2.0F, east[FogMap.STYLES + 2], 0.011F);
        int sent = 0;
        for (int slices : this.make(true).changed()) {
            sent |= slices;
        }
        assertEquals(0, sent, "nothing left to upload");
    }
}
