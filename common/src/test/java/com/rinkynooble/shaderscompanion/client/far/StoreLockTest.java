package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StoreLockTest {
    @TempDir
    Path root;

    @Test
    void aSecondGameKeepsItsHandsOffAnOpenStore() throws IOException {
        Path world = root.resolve("mp-host");
        TestStore first = new TestStore(world.resolve("minecraft_overworld"));
        CapturedSection section = TestStore.section(0, 2, 0, Blocks.STONE, 1);
        first.ingest(section);
        TestStore second = new TestStore(first.folder);
        assertNotNull(second.nodes.diskError);
        assertEquals(1, second.chat.size());
        // It has its own copy in memory meanwhile
        second.ingest(section);
        second.pass(30);
        second.assertStored(section);
        second.nodes.close();

        assertTrue(StoreLock.inUse(world));
        assertThrows(IOException.class, () -> FarFolders.discard(root, world, "a test"));
        first.reopen();
        assertNull(first.nodes.diskError);
        first.assertStored(section);
        first.nodes.close();
        assertFalse(StoreLock.inUse(world));
        FarFolders.discard(root, world, "a test");
        assertFalse(Files.exists(world));
    }
}
