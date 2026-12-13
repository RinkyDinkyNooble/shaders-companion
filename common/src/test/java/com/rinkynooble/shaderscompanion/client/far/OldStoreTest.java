package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What becomes of a store an earlier version wrote: kept, or started over so that it can be filled again. */
class OldStoreTest {
    private static final CapturedSection[] SECTIONS = {TestStore.section(0, 2, 0, Blocks.STONE, 1), TestStore.section(5, 2, 3, Blocks.DIRT, 2)};

    @TempDir
    Path folder;
    private TestStore store;

    /** A store as a version without the journal left it. */
    @BeforeEach
    void write() throws IOException {
        store = new TestStore(folder);
        store.ingest(SECTIONS);
        store.pass(30);
        store.nodes.close();
        Files.delete(folder.resolve(StoreJournal.FILE));
    }

    /** A stamp file that says chunk 0, 0 was read. */
    private void stamps(String file, String magic) throws IOException {
        ByteBuffer out = ByteBuffer.allocate(20).putInt(0x53434900 | magic.charAt(3)).putInt(1).putLong(Node.columnKey(0, 0)).putInt(1234);
        Files.write(folder.resolve(file), out.array());
    }

    private List<String> files() throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(Files::isRegularFile).map(file -> folder.relativize(file).toString()).sorted().toList();
        }
    }

    private void startedOver() throws IOException {
        store.open();
        assertNull(store.nodes.diskError);
        assertEquals(0, store.nodes.sectionsStored);
        assertTrue(store.nodes.importedAt.isEmpty() && store.nodes.servedAt.isEmpty(), "so everything is read or asked for again");
        assertEquals(List.of("format.txt", StoreLock.FILE), files());
        store.ingest(SECTIONS);
        store.reopen();
        store.assertStored(SECTIONS);
    }

    @Test
    void aServersStoreIsKept() {
        store.open();
        assertEquals(2, store.nodes.sectionsStored);
        store.assertStored(SECTIONS);
        for (int level = 0; level < Node.LEVELS; level++) {
            assertNotNull(store.at(level, 5, 40, 5), "level " + level);
        }
    }

    @Test
    void aTestBuildsStoreIsKeptAndItsChunksAreReadAgain() throws IOException {
        stamps(FarDisk.IMPORTED, "SCI2");
        stamps(FarDisk.SERVED, "SCI2");
        store.open();
        assertTrue(store.nodes.importedAt.isEmpty() && store.nodes.servedAt.isEmpty());
        store.assertStored(SECTIONS);
        store.nodes.markImported(Node.columnKey(0, 0), 2000);
        store.reopen();
        assertEquals(2000, store.nodes.importedAt.get(Node.columnKey(0, 0)));
    }

    @Test
    void oneWithChunksReadInTheWrongLightStartsOver() throws IOException {
        stamps(FarDisk.IMPORTED, "SCI1");
        startedOver();
        store.nodes.close();
        stamps(FarDisk.SERVED, "SCI1");
        startedOver();
    }

    @Test
    void oneOfAnotherFormatStartsOver() throws IOException {
        Files.writeString(folder.resolve("format.txt"), "1\nan older one\n");
        startedOver();
    }

    @Test
    void oneThatLostItsIdsStartsOver() throws IOException {
        Files.delete(folder.resolve("states.txt"));
        startedOver();
        assertFalse(store.stateLines().isEmpty());
    }
}
