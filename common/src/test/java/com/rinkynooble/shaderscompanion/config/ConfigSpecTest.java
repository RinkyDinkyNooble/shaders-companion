package com.rinkynooble.shaderscompanion.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.server.ShareConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigSpecTest {
    @TempDir
    Path folder;
    private Path file;

    @BeforeEach
    void file() {
        file = folder.resolve("settings.toml");
    }

    private Map<String, Object> values() throws IOException {
        return Toml.parse(Files.readString(file)).values();
    }

    @Test
    void theDefaultFilesReadBackAsTheyAre() throws IOException {
        for (ConfigSpec spec : new ConfigSpec[]{Config.SPEC, ShareConfig.SPEC}) {
            Files.deleteIfExists(file);
            spec.load(file, null);
            String written = Files.readString(file);
            Map<String, Object> defaults = values();
            assertFalse(defaults.isEmpty());
            spec.load(file, null);
            assertEquals(written, Files.readString(file));
            assertEquals(defaults, values());
        }
    }

    @Test
    void anOlderFileKeepsItsValues() throws IOException {
        // Other comments, another order, keys that came later missing, and one that is gone
        Files.writeString(file, """
                #Pixels per side
                faceSize = 256
                farStoreDiskMb = 900
                enabled = false
                latticeSize = 64
                farTerrain = "companion"
                farHiddenBlocks = ["minecraft:jigsaw", "somemod:*"]
                distantHorizons = true
                """);
        Config.SPEC.load(file, null);
        assertEquals(256, Config.FACE_SIZE.get());
        assertEquals(900, Config.FAR_STORE_DISK_MB.get());
        assertEquals(false, Config.ENABLED.get());
        assertEquals(64, Config.LATTICE_SIZE.get());
        assertEquals("companion", Config.FAR_TERRAIN.get());
        assertEquals(List.of("minecraft:jigsaw", "somemod:*"), Config.FAR_HIDDEN_BLOCKS.get());
        assertEquals(Config.FAR_RANGE.getDefault(), Config.FAR_RANGE.get());
        Map<String, Object> values = values();
        assertEquals(256L, values.get("faceSize"));
        assertEquals("companion", values.get("farTerrain"));
        assertEquals((long) Config.FAR_RANGE.getDefault(), values.get("farRange"));
        assertFalse(values.containsKey("distantHorizons"));
        assertEquals(List.of("faceSize", "farStoreDiskMb", "enabled", "latticeSize"), List.copyOf(values.keySet()).subList(0, 4));
    }

    @Test
    void valuesThatArentValidAreCorrected() throws IOException {
        ConfigSpec.Builder builder = new ConfigSpec.Builder();
        ConfigSpec.IntValue low = builder.defineInRange("low", 5, 1, 10);
        ConfigSpec.IntValue high = builder.defineInRange("high", 5, 1, 10);
        ConfigSpec.IntValue word = builder.defineInRange("word", 5, 1, 10);
        ConfigSpec.BooleanValue text = builder.define("text", false);
        ConfigSpec.ConfigValue<String> choice = builder.defineInList("choice", "auto", List.of("auto", "off"));
        ConfigSpec.ConfigValue<List<? extends String>> list = builder.defineListAllowEmpty(List.of("list"), () -> List.of("x"), entry -> entry instanceof String);
        ConfigSpec spec = builder.build("The defaults are used");
        Files.writeString(file, "low = -3\nhigh = 99\nword = \"many\"\ntext = \"TRUE\"\nchoice = \"always\"\nlist = [1, \"a\", true]\n");
        spec.load(file, null);
        assertEquals(1, low.get());
        assertEquals(10, high.get());
        assertEquals(5, word.get());
        assertEquals(true, text.get());
        assertEquals("auto", choice.get());
        assertEquals(List.of("a"), list.get());
        assertEquals(List.of("a"), values().get("list"));
    }

    @Test
    void aTypoAtTheStartLeavesTheDefaultsAndTheFile() throws IOException {
        String typo = "faceSize = 256\nentities = = true\n";
        Files.writeString(file, typo);
        Config.SPEC.load(file, null);
        assertEquals(Config.FACE_SIZE.getDefault(), Config.FACE_SIZE.get());
        assertFalse(Config.SPEC.known());
        // Changed in the game: it holds, and the file stays the player's
        Config.FACE_SIZE.set(128);
        assertTrue(Config.SPEC.news().contains("settings.toml can't be read: line 2, column 12: "));
        Config.FACE_SIZE.save();
        assertTrue(Config.SPEC.news().contains("isn't saved"));
        assertNull(Config.SPEC.news());
        assertEquals(128, Config.FACE_SIZE.get());
        assertEquals(typo, Files.readString(file));
        try (var files = Files.list(folder)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void aMissingFileIsCopiedFromTheDefaults() throws IOException {
        Path defaults = folder.resolve("defaults.toml");
        Files.writeString(defaults, "faceSize = 128\n");
        Config.SPEC.load(file, defaults);
        assertEquals(128, Config.FACE_SIZE.get());
        assertEquals("faceSize = 128\n", Files.readString(defaults));
    }
}
