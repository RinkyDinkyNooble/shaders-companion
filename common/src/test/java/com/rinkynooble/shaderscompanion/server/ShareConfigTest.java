package com.rinkynooble.shaderscompanion.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShareConfigTest {
    @TempDir
    Path folder;

    private boolean shares(String text) throws IOException {
        Path file = folder.resolve("common.toml");
        if (text != null) {
            Files.writeString(file, text);
        }
        ShareConfig.SPEC.load(file, null);
        return ShareConfig.shares();
    }

    @Test
    void aFileWithATypoSharesNothing() throws IOException {
        assertTrue(shares(null), "a new server's");
        assertFalse(shares("[farShare]\n\tenabled = false\n"));
        assertFalse(shares("[farShare]\n\tenabled = false\n\texcludedDimensions = [\"minecraft:the_nether]\n"));
        assertFalse(shares("[farShare]\n\tenabled = true\n\tradius 64\n"), "nobody knows what it would say");
        assertTrue(ShareConfig.SPEC.news().contains("line 3, column 9: "));
        assertTrue(shares("[farShare]\n\tenabled = true\n"));
    }

    @Test
    void whatIsNeitherTrueNorFalseSharesNothing() throws IOException {
        for (String unclear : new String[]{"0", "\"no\"", "\"off\"", "[]"}) {
            assertFalse(shares("[farShare]\n\tenabled = " + unclear + "\n"), unclear);
            assertTrue(ShareConfig.SPEC.news().contains("farShare.enabled in common.toml was not valid"), unclear);
            assertTrue(Files.readString(folder.resolve("common.toml")).contains("enabled = false"), "and the file says so");
        }
        assertTrue(shares("[farShare]\n\tenabled = true\n\tlan = 0\n"));
        assertFalse(ShareConfig.LAN.get());
        assertTrue(ShareConfig.SPEC.news().contains("farShare.lan in common.toml was not valid"));
        // Another setting's mistake is no answer to this one
        assertTrue(shares("[farShare]\n\tenabled = true\n\tupdates = 0\n"));
        assertTrue(ShareConfig.UPDATES.get());
    }

    @Test
    void aDimensionWithoutBracketsIsExcluded() throws IOException {
        assertTrue(shares("[farShare]\n\texcludedDimensions = \"minecraft:the_nether\"\n"));
        assertEquals(List.of("minecraft:the_nether"), ShareConfig.EXCLUDED_DIMENSIONS.get());
        assertTrue(ShareConfig.SPEC.news().contains("it is now [\"minecraft:the_nether\"]"));
        assertTrue(Files.readString(folder.resolve("common.toml")).contains("excludedDimensions = [\"minecraft:the_nether\"]"), "and the file says so");
    }
}
