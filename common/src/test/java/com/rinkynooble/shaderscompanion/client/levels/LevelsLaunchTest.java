package com.rinkynooble.shaderscompanion.client.levels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LevelsLaunchTest {
    @TempDir
    Path game;

    @Test
    void aFreshModpackHasNone() throws IOException {
        assertNull(LevelsLaunch.earlierSettings(game));
        Files.createDirectories(game.resolve("config/shaderscompanion"));
        Files.writeString(game.resolve("config/shaderscompanion-levels.json"), "{}");
        Files.createDirectories(game.resolve("shaderpacks"));
        Files.writeString(game.resolve("shaderpacks/ABZA Shader.zip"), "");
        assertNull(LevelsLaunch.earlierSettings(game));
    }

    @ParameterizedTest
    @ValueSource(strings = {"options.txt", "config/oculus.properties", "config/iris.properties", "shaderpacks/ABZA Shader.zip.txt"})
    void anyOfTheseMeansThePlayerHasSettings(String file) throws IOException {
        Files.createDirectories(game.resolve(file).getParent());
        Files.writeString(game.resolve(file), "");
        assertEquals(file, LevelsLaunch.earlierSettings(game));
    }

    /** A first start that ended before the choice: Oculus has written its settings file by then. */
    @Test
    void whatOculusWritesByItselfIsNoSettingOfThePlayers() throws IOException {
        List<String> lines = List.of("#This file stores configuration options for Iris, such as the currently active shaderpack", "#Wed Dec 30 21:00:00 CET 2026",
                "colorSpace=SRGB", "disableUpdateMessage=false", "enableDebugOptions=false", "enableShaders=true", "maxShadowRenderDistance=32", "shaderPack=");
        Path file = game.resolve("config/oculus.properties");
        Files.createDirectories(file.getParent());
        Files.write(file, lines);
        assertNull(LevelsLaunch.earlierSettings(game));
        for (String own : List.of("shaderPack=ABZA Shader.zip", "enableShaders=false", "maxShadowRenderDistance=16", "colorSpace=DCI_P3", "somethingNew=1")) {
            // Of two lines for one name the later one counts
            Files.writeString(file, String.join("\n", lines) + "\n" + own);
            assertEquals("config/oculus.properties", LevelsLaunch.earlierSettings(game), own);
        }
        Files.write(file, lines);
        Files.writeString(game.resolve("options.txt"), "");
        assertEquals("options.txt", LevelsLaunch.earlierSettings(game));
    }
}
