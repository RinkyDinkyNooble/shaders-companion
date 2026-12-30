package com.rinkynooble.shaderscompanion.client.levels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The example file for ABZA Shader, with the score and the level it gives. */
class RecommendationTest {
    private static LevelsFile abza;

    @BeforeAll
    static void readExample() throws IOException {
        LevelsReader.Result result = LevelsReader.read(Files.readString(Path.of(System.getProperty("shaderscompanion.api"), "shaderscompanion-levels.json")));
        assertEquals("[] []", result.errors() + " " + result.warnings());
        abza = result.file();
    }

    private static Hardware hardware(String renderer, int memory, int width, int height, boolean gl43) {
        return new Hardware(renderer, CardName.clean(renderer), memory, width, height, gl43);
    }

    private static String level(Hardware hardware) {
        return Recommendation.of(abza, hardware, level -> true).level().id();
    }

    @Test
    void theScreenCounts() {
        assertEquals(100, Score.of(100, 1920, 1080));
        assertEquals(62, Score.of(100, 2560, 1440));
        assertEquals(29, Score.of(100, 3840, 2160));
        assertEquals(100, Score.of(100, 0, 0));
    }

    @Test
    void theScoreChooses() {
        assertEquals("ultra", level(hardware("NVIDIA GeForce RTX 5050/PCIe/SSE2", 8151, 1920, 1080, true)));
        assertEquals("medium", level(hardware("NVIDIA GeForce RTX 5050/PCIe/SSE2", 8151, 2560, 1440, true)));
        assertEquals("off", level(hardware("NVIDIA GeForce RTX 5050/PCIe/SSE2", 8151, 3840, 2160, true)));
        assertEquals("off", level(hardware("Intel(R) UHD Graphics 620", 0, 1920, 1080, true)));
        assertEquals("off", level(hardware("llvmpipe (LLVM 15.0.7, 256 bits)", 0, 1920, 1080, true)));
    }

    @Test
    void maximumIsNeverRecommended() {
        assertEquals("ultra", level(hardware("NVIDIA GeForce RTX 5090/PCIe/SSE2", 32000, 1920, 1080, true)));
    }

    @Test
    void anUnknownCardGetsTheLowestWithShaders() {
        assertEquals("low", level(hardware("Some Future Card 9000", 0, 1920, 1080, true)));
        LevelsFile without = new LevelsFile(true, null, abza.cards(), abza.levels());
        assertEquals("low", Recommendation.of(without, hardware("NV136", 0, 1920, 1080, true), level -> true).level().id());
    }

    @Test
    void levelsThatCannotBeUsedAreLeftOut() {
        assertEquals("off", level(hardware("NVIDIA GeForce RTX 5050/PCIe/SSE2", 8151, 1920, 1080, false)));
        assertEquals("off", level(hardware("Some Future Card 9000", 0, 1920, 1080, false)));
        assertEquals("off", Recommendation.of(abza, hardware("NVIDIA GeForce RTX 5050/PCIe/SSE2", 0, 1920, 1080, true),
                level -> !level.shaders()).level().id());
        assertNull(Recommendation.of(abza, hardware("NVIDIA GeForce RTX 5050/PCIe/SSE2", 0, 1920, 1080, true), level -> false).level());
    }

    @Test
    void littleMemoryRulesALevelOut() {
        LevelsFile file = LevelsReader.read("""
                { "levels": [ { "id": "light", "name": "Light", "minScore": 0, "pack": "A.zip" },
                              { "id": "full", "name": "Full", "minScore": 50, "minVramMb": 8192, "pack": "A.zip" } ] }""").file();
        String card = "NVIDIA GeForce RTX 3060/PCIe/SSE2";
        assertEquals("full", Recommendation.of(file, hardware(card, 8151, 1920, 1080, true), level -> true).level().id());
        assertEquals("light", Recommendation.of(file, hardware(card, 6144, 1920, 1080, true), level -> true).level().id());
        assertEquals("full", Recommendation.of(file, hardware(card, 0, 1920, 1080, true), level -> true).level().id());
    }
}
