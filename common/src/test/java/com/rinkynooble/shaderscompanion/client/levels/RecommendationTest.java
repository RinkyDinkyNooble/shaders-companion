package com.rinkynooble.shaderscompanion.client.levels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The example file for ABZA Shader, with the score and the level it gives. */
class RecommendationTest {
    private static final Map<String, CardSpecs> TABLE = CardSpecs.table();
    private static final Pixels FULL_HD = new Pixels(1920, 1080);
    private static LevelsFile example;

    @BeforeAll
    static void readExample() throws IOException {
        LevelsReader.Result result = LevelsReader.read(Files.readString(Path.of(System.getProperty("shaderscompanion.api"), "shaderscompanion-levels.json")));
        assertEquals("[] []", result.errors() + " " + result.warnings());
        example = result.file();
    }

    private static Card card(String name, int memoryMb) {
        return Card.of(new Hardware(name, name, 0, memoryMb, memoryMb > 0, true), TABLE, Map.of());
    }

    private static String level(LevelsFile file, String card, int memoryMb, Pixels pixels, Predicate<Level> usable) {
        Level level = Recommendation.of(file, card(card, memoryMb), pixels, usable).level();
        return level == null ? null : level.id();
    }

    private static int score(double points, int width, int height) {
        return Recommendation.of(example, new Card("", points, Card.Basis.SPECS, 0), new Pixels(width, height), level -> true).score();
    }

    @Test
    void thePixelsCount() {
        assertEquals(100, score(100, 1920, 1080));
        assertEquals(62, score(100, 2560, 1440));
        assertEquals(29, score(100, 3840, 2160));
        assertEquals(100, score(100, 0, 0));
    }

    /** What common cards get at 1920 x 1080, 2560 x 1440 and 3840 x 2160. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            GeForce GTX 1060 6GB        | low    | low    | off
            GeForce GTX 1650            | low    | off    | off
            GeForce RTX 3060            | ultra  | high   | low
            GeForce RTX 4060            | ultra  | ultra  | low
            GeForce RTX 4060 Laptop GPU | ultra  | medium | low
            GeForce RTX 5050            | ultra  | high   | low
            GeForce RTX 4070 SUPER      | ultra  | ultra  | ultra
            Radeon RX 580               | medium | low    | off
            Radeon RX 6600              | high   | medium | low
            Radeon RX 7800 XT           | ultra  | ultra  | medium
            Arc B580                    | ultra  | high   | low
            Radeon 780M                 | off    | off    | off
            Intel UHD Graphics 630      | off    | off    | off
            """)
    void commonCards(String card, String fullHd, String quadHd, String fourK) {
        assertEquals(fullHd, level(example, card, 0, FULL_HD, level -> true));
        assertEquals(quadHd, level(example, card, 0, new Pixels(2560, 1440), level -> true));
        assertEquals(fourK, level(example, card, 0, new Pixels(3840, 2160), level -> true));
    }

    @Test
    void maximumIsNeverRecommended() {
        assertEquals("ultra", level(example, "GeForce RTX 5090", 0, FULL_HD, level -> true));
    }

    @Test
    void anUnknownCardGetsTheFilesLevelOrTheLowestWithShaders() {
        assertEquals("off", level(example, "Some Future Card 9000", 0, FULL_HD, level -> true));
        LevelsFile without = new LevelsFile(true, null, example.cards(), example.levels());
        assertEquals("low", level(without, "NV136", 0, FULL_HD, level -> true));
        assertEquals("off", level(without, "Some Future Card 9000", 0, FULL_HD, level -> !level.shaders()));
    }

    @Test
    void levelsThatCannotBeUsedAreLeftOut() {
        assertEquals("off", level(example, "GeForce RTX 5050", 0, FULL_HD, level -> !level.needsGl43()));
        assertNull(level(example, "GeForce RTX 5050", 0, FULL_HD, level -> false));
    }

    @Test
    void littleMemoryRulesALevelOut() {
        LevelsFile file = LevelsReader.read("""
                { "levels": [ { "id": "light", "name": "Light", "minScore": 0, "pack": "A.zip" },
                              { "id": "full", "name": "Full", "minScore": 50, "minVramMb": 8192, "pack": "A.zip" } ] }""").file();
        assertEquals("full", level(file, "GeForce RTX 3060", 8151, FULL_HD, level -> true));
        assertEquals("light", level(file, "GeForce RTX 3060", 6144, FULL_HD, level -> true));
        assertEquals("full", level(file, "Radeon 8060S", 0, FULL_HD, level -> true), "shared memory rules nothing out");
    }
}
