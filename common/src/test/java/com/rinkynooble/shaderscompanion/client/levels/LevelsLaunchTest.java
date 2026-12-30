package com.rinkynooble.shaderscompanion.client.levels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
}
