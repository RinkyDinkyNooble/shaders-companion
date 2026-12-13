package com.rinkynooble.shaderscompanion.server;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
}
