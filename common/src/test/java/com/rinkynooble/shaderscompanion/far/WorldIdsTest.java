package com.rinkynooble.shaderscompanion.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorldIdsTest {
    @TempDir
    Path save;

    @Test
    void aSaveKeepsTheIdItGot() throws IOException {
        assertNull(WorldIds.read(save));
        String id = WorldIds.readOrCreate(save);
        assertTrue(WorldIds.valid(id));
        assertEquals(id, WorldIds.read(save));
        assertEquals(id, WorldIds.readOrCreate(save));
    }

    @Test
    void aFileWithoutAValidIdIsReplaced() throws IOException {
        String first = WorldIds.readOrCreate(save);
        Path file = save.resolve("data").resolve(WorldIds.SAVE_FILE);
        for (String bad : new String[]{"", "# only a comment\n", "../../elsewhere\n", "a".repeat(WorldIds.MAX_LENGTH + 1), "x".repeat(5000)}) {
            Files.writeString(file, bad);
            assertNull(WorldIds.read(save), bad);
        }
        String second = WorldIds.readOrCreate(save);
        assertNotEquals(first, second);
        assertEquals(second, WorldIds.read(save));
    }

    @Test
    void whatCanBeAnId() {
        assertTrue(WorldIds.valid("2f1c.My_World-1"));
        for (String bad : new String[]{null, "", "a b", "a/b", "a\\b", "é", "a\n"}) {
            assertFalse(WorldIds.valid(bad), bad);
        }
    }
}
