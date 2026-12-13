package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What a store makes of a folder that wasn't closed, lost files or parts of them, or is ahead of its world. */
class CrashedStoreTest {
    private static final Block[] BLOCKS = {Blocks.STONE, Blocks.DIRT, Blocks.GRANITE, Blocks.SAND, Blocks.CLAY};

    @TempDir
    Path folder;

    /** The folder as it is on the disk at this moment, as a killed game leaves it. */
    private Path snapshot(TestStore store, String name) throws IOException {
        Path copy = folder.resolve(name);
        try (Stream<Path> walk = Files.walk(store.folder)) {
            for (Path path : walk.toList()) {
                Path to = copy.resolve(store.folder.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(to);
                } else {
                    Files.copy(path, to);
                }
            }
        }
        return copy;
    }

    /** Every coarser level holds exactly what its children would make of it again. */
    private static void assertLevelsAgree(TestStore store) {
        for (int level = 1; level < Node.LEVELS; level++) {
            int size = Node.SIZE << level;
            for (int x = Math.floorDiv(-200, size); x <= Math.floorDiv(200, size); x++) {
                for (int z = Math.floorDiv(-200, size); z <= Math.floorDiv(200, size); z++) {
                    for (int y = Math.floorDiv(TestStore.MIN_Y, size); y <= Math.floorDiv(TestStore.MAX_Y - 1, size); y++) {
                        assertNodeAgrees(store, level, x, y, z);
                    }
                }
            }
        }
    }

    private static void assertNodeAgrees(TestStore store, int level, int x, int y, int z) {
        Node node = store.nodes.read(level, x, y, z);
        for (int octant = 0; octant < 8; octant++) {
            long key = Node.childKey(Node.key(level, x, y, z), octant);
            Node child = store.nodes.read(level - 1, Node.keyX(key), Node.keyY(key), Node.keyZ(key));
            if (child == null || child.known == 0) {
                continue;
            }
            assertNotNull(node, "level " + level + " lacks " + x + " " + y + " " + z);
            Node expected = new Node(level, x, y, z);
            new CoarseLevels(store.nodes).fold(child, expected, octant);
            for (int i = 0; i < Node.VOXELS; i++) {
                if (expected.state[i] != StateIds.UNKNOWN && expected.state[i] != node.state(i)) {
                    assertEquals(expected.state[i], node.state(i), "level " + level + " node " + x + " " + y + " " + z + " voxel " + i);
                }
            }
        }
    }

    @Test
    void aKilledGameLeavesNoHoles() throws IOException {
        Random random = new Random(5);
        TestStore store = new TestStore(folder.resolve("store"));
        List<Path> killed = new ArrayList<>();
        for (int round = 0; round < 6; round++) {
            for (int i = 0; i < 12; i++) {
                store.ingest(TestStore.section(random.nextInt(20) - 10, random.nextInt(10) - 3, random.nextInt(20) - 10, BLOCKS[random.nextInt(BLOCKS.length)], random.nextInt()));
            }
            // Killed at any time: between a change, its writing and the rebuilds of the levels above it
            store.pass(1 + random.nextInt(13));
            killed.add(snapshot(store, "killed" + round));
            // The same as a version without the journal leaves it
            Path older = snapshot(store, "older" + round);
            Files.deleteIfExists(older.resolve(StoreJournal.FILE));
            killed.add(older);
        }
        for (Path copy : killed) {
            if (!Files.exists(copy.resolve("L0"))) {
                continue;
            }
            TestStore after = new TestStore(copy);
            after.pass(60);
            assertLevelsAgree(after);
            // And it is all on the disk: the next session has nothing left to finish
            after.reopen();
            assertEquals(0, after.nodes.rebuildsWaiting());
            assertLevelsAgree(after);
            after.nodes.close();
        }
        store.nodes.close();
    }

    @Test
    void aGameKilledBetweenTwoFilesLeavesNoHoles() throws IOException {
        TestStore store = new TestStore(folder.resolve("store"));
        // The file of level 1 can't be written, those of the other levels are
        Files.createDirectories(store.folder.resolve("L1").resolve("r.0.0.scf"));
        store.ingest(TestStore.section(0, 2, 0, Blocks.STONE, 1));
        store.pass(30);
        Path copy = snapshot(store, "killed");
        assertTrue(Files.isRegularFile(copy.resolve("L2").resolve("r.0.0.scf")));
        Files.delete(copy.resolve("L1").resolve("r.0.0.scf"));
        TestStore after = new TestStore(copy);
        after.pass(60);
        assertLevelsAgree(after);
    }

    @Test
    void lostLevelsAreBuiltAgain() throws IOException {
        TestStore store = new TestStore(folder.resolve("store"));
        for (int i = 0; i < 10; i++) {
            store.ingest(TestStore.section(i, 2, -i, BLOCKS[i % 5], i));
        }
        store.nodes.close();
        Files.delete(store.folder.resolve("L1").resolve("r.0.-1.scf"));
        Files.delete(store.folder.resolve("L4").resolve("r.0.-1.scf"));
        // And a file that isn't one any more
        Files.write(store.folder.resolve("L2").resolve("r.0.-1.scf"), new byte[3000]);
        store.open();
        store.pass(60);
        assertLevelsAgree(store);
    }

    @Test
    void damagedNodesComeBack() throws IOException {
        TestStore store = new TestStore(folder.resolve("store"));
        CapturedSection section = TestStore.section(0, 2, 0, Blocks.STONE, 1);
        store.ingest(section);
        store.nodes.markImported(Node.columnKey(0, 0), 1234);
        store.nodes.markImported(Node.columnKey(9, 0), 1234);
        store.nodes.close();
        // Every blob of levels 0 and 1 spoilt, the tables left as they are
        for (int level = 0; level < 2; level++) {
            Path file = store.folder.resolve("L" + level).resolve("r.0.0.scf");
            try (FarRegion region = new FarRegion(file, level, 0, 0, Math.floorDiv(TestStore.MIN_Y, 32 << level),
                    Math.floorDiv(TestStore.MAX_Y - 1, 32 << level) - Math.floorDiv(TestStore.MIN_Y, 32 << level) + 1, FarDisk.SECTOR_BYTES);
                 RandomAccessFile raw = new RandomAccessFile(file.toFile(), "rw")) {
                assertFalse(region.startedOver);
                for (int slot = 0; slot < region.slots; slot++) {
                    if (region.kind[slot] == FarRegion.BLOB) {
                        raw.seek((long) region.sector[slot] * FarDisk.SECTOR_BYTES + 20);
                        raw.writeInt(0x12345678);
                    }
                }
            }
        }
        store.open();
        // Found by the mesher, as a rule
        store.nodes.recheck(Node.key(0, 0, 1, 0));
        store.nodes.recheck(Node.key(1, 0, 0, 0));
        assertNull(store.at(0, 5, 40, 5));
        assertEquals(0, store.nodes.importedAt.get(Node.columnKey(0, 0)), "read again by the import");
        assertEquals(1234, store.nodes.importedAt.get(Node.columnKey(9, 0)));
        long stored = store.nodes.sessionNew;
        store.ingest(section);
        assertEquals(stored + 1, store.nodes.sessionNew, "its hash doesn't make it count as unchanged");
        store.pass(60);
        store.reopen();
        store.assertStored(section);
        assertLevelsAgree(store);
    }

    @Test
    void aDamagedTableEntryIsFoundOnce() throws IOException {
        TestStore store = new TestStore(folder.resolve("store"));
        store.ingest(TestStore.section(0, 2, 0, Blocks.STONE, 1));
        store.nodes.markImported(Node.columnKey(0, 0), 1234);
        store.nodes.close();
        int slot;
        try (FarRegion region = new FarRegion(store.folder.resolve("L0").resolve("r.0.0.scf"), 0, 0, 0, -2, 12, FarDisk.SECTOR_BYTES)) {
            slot = region.slot(0, 1, 0);
        }
        try (RandomAccessFile raw = new RandomAccessFile(store.folder.resolve("L0").resolve("r.0.0.scf").toFile(), "rw")) {
            raw.seek(64 + (long) slot * FarRegion.ENTRY_BYTES);
            raw.writeInt(0x7F7F7F7F);
        }
        store.open();
        assertEquals(1, store.nodes.stored.disk.damaged);
        assertEquals(0, store.nodes.importedAt.get(Node.columnKey(0, 0)));
        assertEquals(0, store.nodes.sectionsStored);
        store.reopen();
        assertEquals(0, store.nodes.stored.disk.damaged);
    }

    @Test
    void aWorldPutBackInTimeIsReadAgain() {
        TestStore store = new TestStore(folder.resolve("store"));
        long column = Node.columnKey(0, 0);
        store.ingest(TestStore.section(0, 2, 0, Blocks.STONE, 1));
        store.nodes.markImported(column, 1234);
        store.worldTime = 9000;
        store.reopen();
        assertEquals(1234, store.nodes.importedAt.get(column), "the same time");
        store.worldTime = 12000;
        store.reopen();
        assertEquals(1234, store.nodes.importedAt.get(column), "a later one");
        store.ingest(TestStore.section(1, 2, 0, Blocks.STONE, 1));
        store.nodes.close();
        store.worldTime = 8000;
        store.open();
        assertEquals(0, store.nodes.importedAt.get(column));
        assertNotEquals(0, store.nodes.sectionsStored, "what is stored stays until it is read again");
    }

    @Test
    void theJournalComesBackAndADamagedOneIsLeftOut() throws IOException {
        Long2ByteOpenHashMap unfinished = new Long2ByteOpenHashMap();
        Random random = new Random(1);
        for (int i = 0; i < 100; i++) {
            StoreJournal.add(unfinished, Node.key(1 + random.nextInt(6), random.nextInt(), random.nextInt(), random.nextInt()), 1 + random.nextInt(255));
        }
        StoreJournal journal = new StoreJournal(77, unfinished);
        journal.write(folder);
        assertEquals(journal, StoreJournal.read(folder));
        Path file = folder.resolve(StoreJournal.FILE);
        byte[] bytes = Files.readAllBytes(file);
        for (int length : new int[]{0, 3, 15, 16, bytes.length - 9}) {
            Files.write(file, java.util.Arrays.copyOf(bytes, length));
            assertNull(StoreJournal.read(folder));
        }
        Files.delete(file);
        assertNull(StoreJournal.read(folder));
    }
}
