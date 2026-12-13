package com.rinkynooble.shaderscompanion.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** When the pack in the jar replaces the one in shaderpacks. */
class BundledPackTest {
    @TempDir
    Path game;
    private Path shaderpacks;
    private Path pack;
    private Path record;

    @BeforeEach
    void folders() {
        shaderpacks = game.resolve("shaderpacks");
        pack = shaderpacks.resolve(BundledPack.FILE_NAME);
        record = game.resolve("config").resolve("shaderscompanion").resolve("bundled-pack.properties");
    }

    private void install(String content, Map<String, String> released) throws IOException {
        BundledPack.install(content.getBytes(StandardCharsets.UTF_8), "Pack " + content, released, shaderpacks, record);
    }

    private static String hash(String content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void itIsInstalledAndUpdatedWithTheMod() throws IOException {
        install("one", Map.of());
        assertEquals("one", Files.readString(pack));
        install("two", Map.of());
        assertEquals("two", Files.readString(pack));
        assertEquals("Pack two installed, replacing Pack one", BundledPack.status);
        try (Stream<Path> files = Files.list(shaderpacks)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void aPlayersOwnFileIsLeftAlone() throws IOException {
        Files.createDirectories(shaderpacks);
        Files.writeString(pack, "mine");
        install("one", Map.of());
        assertEquals("mine", Files.readString(pack));
        assertFalse(Files.exists(record));
    }

    @Test
    void aReleasedCopyIsTheModsWhateverTheRecordSays() throws Exception {
        install("old", Map.of());
        // A modpack update brings its author's record, for the pack of the mod it updates to
        Files.writeString(record, "pack=Pack new\nsha256=" + hash("new") + "\n");
        install("new", Map.of(hash("old"), "Pack old"));
        assertEquals("new", Files.readString(pack));
        assertEquals("Pack new installed, replacing Pack old", BundledPack.status);
        // Or the config folder is gone
        Files.delete(record);
        install("newer", Map.of(hash("new"), "Pack new"));
        assertEquals("newer", Files.readString(pack));
    }

    @Test
    void theJarListsTheReleasedPacks() throws IOException {
        Map<String, String> released = BundledPack.releasedPacks();
        assertTrue(released.containsValue("ABZA Shader 3.1.0"));
        assertTrue(released.keySet().stream().allMatch(hash -> hash.matches("[0-9a-f]{64}")));
    }

    @Test
    void itsSettingIsReadFromTheDefaultsWhileThereIsNoFile() throws IOException {
        Path config = game.resolve("client.toml");
        Path defaults = game.resolve("defaults.toml");
        assertFalse(BundledPack.turnedOff(config, defaults));
        Files.writeString(defaults, "enabled = true\n  installBundledPack = false\n");
        assertTrue(BundledPack.turnedOff(config, defaults));
        Files.writeString(config, "#installBundledPack = false\ninstallBundledPack = true\n");
        assertFalse(BundledPack.turnedOff(config, defaults));
    }
}
