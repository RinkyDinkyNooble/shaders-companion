package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** A read or write that fails costs time, never what is stored, and the store goes on once the disk works again. */
class FailingDiskTest {
    @TempDir
    Path folder;

    /** Puts a folder where a file belongs, so that opening it fails; what was there is kept beside it. */
    private static void block(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        if (Files.exists(file)) {
            Files.move(file, file.resolveSibling("aside." + file.getFileName()));
        }
        Files.createDirectory(file);
    }

    private static void unblock(Path file) throws IOException {
        Files.delete(file);
        Path aside = file.resolveSibling("aside." + file.getFileName());
        if (Files.exists(aside)) {
            Files.move(aside, file);
        }
    }

    private Path region(int level) {
        return folder.resolve("L" + level).resolve("r.0.0.scf");
    }

    @Test
    void whatIsStoredComesBack() {
        TestStore store = new TestStore(folder);
        CapturedSection[] sections = {TestStore.section(0, 2, 0, Blocks.STONE, 1), TestStore.section(1, 2, 0, Blocks.DIRT, 2),
                TestStore.section(0, 3, 0, null, 0), TestStore.section(40, -4, -30, Blocks.STONE, 3)};
        store.ingest(sections);
        store.pass(60);
        store.reopen();
        assertEquals(4, store.nodes.sectionsStored);
        store.assertStored(sections);
        for (int level = 0; level < Node.LEVELS; level++) {
            assertNotNull(store.at(level, 5, 40, 5), "level " + level);
        }
        assertTrue(store.chat.isEmpty());
    }

    @Test
    void aFailedWriteIsMadeUpForLater() throws IOException {
        TestStore store = new TestStore(folder);
        block(region(0));
        CapturedSection first = TestStore.section(0, 2, 0, Blocks.STONE, 1);
        CapturedSection second = TestStore.section(2, 2, 0, Blocks.DIRT, 2);
        // A region file that can be written still is
        CapturedSection elsewhere = TestStore.section(40, 2, 0, Blocks.STONE, 3);
        store.ingest(first, elsewhere);
        store.pass(20);
        assertTrue(store.chat.isEmpty(), "said nothing yet");
        assertTrue(Files.isRegularFile(folder.resolve("L0").resolve("r.2.0.scf")));
        store.ingest(second);
        store.pass(60);
        assertEquals(1, store.chat.size(), () -> "said once: " + store.chat);
        store.pass(600);
        assertEquals(1, store.chat.size(), () -> "said once: " + store.chat);
        assertNotNull(store.nodes.diskTrouble());
        store.assertStored(first, second, elsewhere);

        unblock(region(0));
        store.pass(301);
        assertEquals(2, store.chat.size(), () -> "and that it works again: " + store.chat);
        assertNull(store.nodes.diskTrouble());
        store.reopen();
        store.assertStored(first, second, elsewhere);
    }

    /** The import stamps as they are in the folder. */
    private LongSet stamped() {
        return new FarDisk(folder, new StateIds(), new BiomeIds(), TestStore.MIN_Y, TestStore.MAX_Y).readStamps(FarDisk.IMPORTED).keySet();
    }

    @Test
    void aFileThatStaysUnwritableHoldsNothingElseBack() throws IOException {
        TestStore store = new TestStore(folder);
        block(region(0));
        store.ingest(TestStore.section(0, 2, 0, Blocks.STONE, 1), TestStore.section(40, 2, 0, Blocks.STONE, 2));
        store.nodes.markImported(Node.columnKey(0, 0), 1234);
        store.nodes.markImported(Node.columnKey(40, 0), 1234);
        store.pass(400);
        assertNotNull(store.nodes.diskTrouble());
        assertEquals(Set.of(Node.columnKey(40, 0)), stamped(), "what isn't on the disk isn't stamped");
        // It is tried again in some minutes; the rest goes on
        store.ingest(TestStore.section(60, 2, 0, Blocks.DIRT, 3));
        store.nodes.markImported(Node.columnKey(60, 0), 1234);
        store.nodes.stored.disk.lost.add(Node.key(1, 10, 0, 0));
        store.pass(60);
        assertNotNull(store.nodes.diskTrouble());
        assertTrue(Files.isRegularFile(folder.resolve("L0").resolve("r.3.0.scf")));
        assertEquals(Set.of(Node.columnKey(40, 0), Node.columnKey(60, 0)), stamped());
        assertEquals(0, store.nodes.rebuildsWaiting(), "a damaged node is built again meanwhile");
        unblock(region(0));
        store.pass(311);
        assertEquals(Set.of(Node.columnKey(0, 0), Node.columnKey(40, 0), Node.columnKey(60, 0)), stamped());
        assertEquals(2, store.chat.size(), () -> "that it fails, and that it works again: " + store.chat);
        store.reopen();
        store.assertStored(TestStore.section(0, 2, 0, Blocks.STONE, 1), TestStore.section(40, 2, 0, Blocks.STONE, 2), TestStore.section(60, 2, 0, Blocks.DIRT, 3));
    }

    @Test
    @Timeout(value = 120, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void whatIsGivenUpForOneFileIsMadeAgain() throws IOException {
        TestStore store = new TestStore(folder);
        block(region(1));
        store.nodes.stored.memoryBytes = 0;
        store.nodes.setCacheMb(0);
        CapturedSection[] sections = new CapturedSection[40];
        for (int i = 0; i < sections.length; i++) {
            sections[i] = TestStore.section(i % 16, 2, i / 16, Blocks.STONE, i);
        }
        store.ingest(sections);
        store.pass(60);
        assertTrue(store.nodes.dropped[1] > 0);
        assertEquals(0, store.nodes.dropped[0] + store.nodes.dropped[2], "the other files' nodes are written");
        unblock(region(1));
        store.pass(330);
        store.nodes.setCacheMb(64);
        store.reopen();
        assertEquals(0, store.nodes.rebuildsWaiting());
        store.assertStored(sections);
        CrashedStoreTest.assertLevelsAgree(store);
    }

    @Test
    void whatIsGivenUpComesBackWithTheDiskAlone() throws IOException {
        TestStore store = new TestStore(folder);
        CapturedSection[] sections = {TestStore.section(0, 2, 0, Blocks.STONE, 1), TestStore.section(3, 2, 0, Blocks.DIRT, 2)};
        store.ingest(sections);
        store.pass(60);
        block(folder.resolve(StoreJournal.FILE));
        store.ingest(TestStore.section(0, 2, 0, Blocks.DIRT, 3));
        store.pass(60);
        // Something that didn't change leaves the cache while there is no memory for what waits
        store.nodes.stored.memoryBytes = 0;
        store.nodes.stored.leaving(new Node(0, 9, 9, 9));
        assertTrue(store.nodes.stored.nothingWaits());
        assertTrue(store.nodes.rebuildsWaiting() > 0);
        unblock(folder.resolve(StoreJournal.FILE));
        // Nothing changes from here on
        store.pass(330);
        assertEquals(0, store.nodes.rebuildsWaiting());
    }

    @Test
    void aFileThatStaysUnreadableHoldsNoOtherBack() throws IOException {
        TestStore store = new TestStore(folder);
        store.ingest(TestStore.section(0, 2, 0, Blocks.STONE, 1), TestStore.section(40, 2, 0, Blocks.STONE, 2));
        store.nodes.close();
        Path other = folder.resolve("L0").resolve("r.2.0.scf");
        block(region(0));
        block(other);
        store.open();
        assertNull(store.at(0, 5, 40, 5));
        assertNull(store.at(0, 40 * 16 + 5, 40, 5));
        List<Long> told = new ArrayList<>();
        store.nodes.changeListener = told::add;
        unblock(other);
        store.pass(60);
        assertEquals(List.of(Node.key(0, 20, 1, 0)), told);
        assertNotNull(store.at(0, 40 * 16 + 5, 40, 5));
    }

    @Test
    void theIdsNeverGetALineTwice() throws IOException {
        TestStore store = new TestStore(folder);
        store.ingest(TestStore.section(0, 2, 0, Blocks.STONE, 1));
        store.pass(20);
        List<String> before = store.stateLines();
        // An append that failed after some of its bytes were written
        Files.writeString(folder.resolve("states.txt"), "minecraft:dirt\nminecraft:gra", StandardOpenOption.APPEND);
        store.ingest(TestStore.section(1, 2, 0, Blocks.DIRT, 2));
        store.pass(20);
        // One that fails before any is
        block(folder.resolve("states.txt"));
        store.ingest(TestStore.section(2, 2, 0, Blocks.GRANITE, 3));
        store.pass(60);
        unblock(folder.resolve("states.txt"));
        store.pass(301);
        List<String> expected = new ArrayList<>(before);
        expected.add("minecraft:dirt");
        expected.add("minecraft:granite");
        assertEquals(expected, store.stateLines());
        assertEquals(expected.size(), new HashSet<>(expected).size());
        store.reopen();
        store.assertStored(TestStore.section(2, 2, 0, Blocks.GRANITE, 3));
        assertEquals(Blocks.GRANITE.defaultBlockState(), store.at(1, 40, 40, 8));
    }

    @Test
    void whatCantBeReadIsNeverWrittenOver() throws IOException {
        TestStore store = new TestStore(folder);
        CapturedSection first = TestStore.section(0, 2, 0, Blocks.STONE, 1);
        CapturedSection second = TestStore.section(1, 2, 0, Blocks.DIRT, 2);
        store.ingest(first);
        store.reopen();
        store.nodes.close();
        for (int level = 0; level < Node.LEVELS; level++) {
            block(region(level));
        }
        store.open();
        assertNull(store.nodes.diskError);
        assertNull(store.at(0, 5, 40, 5), "counts as not stored");
        List<Long> told = new ArrayList<>();
        store.nodes.changeListener = told::add;
        // Another section of the same node, and of the same nodes above it
        store.ingest(second);
        store.pass(60);
        told.clear();
        for (int level = 0; level < Node.LEVELS; level++) {
            unblock(region(level));
        }
        store.pass(301);
        assertTrue(told.contains(Node.key(0, 0, 1, 0)), "what couldn't be read is drawn now");
        assertNotNull(store.at(0, 5, 40, 5));
        store.reopen();
        store.assertStored(first, second);
        assertEquals(Blocks.STONE.defaultBlockState(), store.at(2, 4, 40, 4));
        assertEquals(Blocks.DIRT.defaultBlockState(), store.at(2, 20, 40, 4));
    }

    @Test
    void closingWhileTheDiskFailsLosesOnlyWhatChanged() throws IOException {
        TestStore store = new TestStore(folder);
        CapturedSection first = TestStore.section(0, 2, 0, Blocks.STONE, 1);
        store.ingest(first);
        store.reopen();
        store.nodes.close();
        block(region(0));
        store.open();
        store.ingest(TestStore.section(1, 2, 0, Blocks.DIRT, 2));
        store.pass(20);
        store.nodes.close();
        unblock(region(0));
        store.open();
        store.assertStored(first);
    }

    @Test
    void whatDoesntFitInMemoryComesAgainLater() throws IOException {
        TestStore store = new TestStore(folder);
        for (int level = 0; level < Node.LEVELS; level++) {
            block(region(level));
        }
        store.nodes.stored.memoryBytes = 4000;
        CapturedSection[] sections = new CapturedSection[40];
        for (int i = 0; i < sections.length; i++) {
            sections[i] = TestStore.section(i % 16, 2, i / 16, Blocks.STONE, i);
            store.nodes.markImported(Node.columnKey(i % 16, i / 16), 1234);
        }
        store.ingest(sections);
        store.nodes.setCacheMb(0);
        store.pass(60);
        assertTrue(store.nodes.dropped[0] > 0);
        for (int level = 0; level < Node.LEVELS; level++) {
            unblock(region(level));
        }
        store.pass(301);
        store.nodes.setCacheMb(64);
        store.reopen();
        // Every column is either stored as it was or not marked as read
        for (int i = 0; i < sections.length; i++) {
            long before = store.nodes.sessionUnchanged;
            store.ingest(sections[i]);
            assertTrue(store.nodes.sessionUnchanged > before || store.nodes.importedAt.get(Node.columnKey(i % 16, i / 16)) == 0, "column " + i);
        }
        assertEquals(0, store.nodes.importedAt.get(Node.columnKey(0, 0)));
    }

    @Test
    void withoutADiskTheFinestNodesGoFirst() {
        List<Long> dropped = new ArrayList<>();
        StoredNodes stored = new StoredNodes(null, new StoredNodes.Owner() {
            @Override
            public void readableAgain(long key) {
            }

            @Override
            public void dropped(long key, EncodedNode node) {
                dropped.add(key);
            }

            @Override
            public void writableAgain() {
            }

            @Override
            public void tell(String line) {
            }

            @Override
            public void unfinished(Long2ByteMap unfinished) {
            }

            @Override
            public long worldTime() {
                return StoreJournal.NO_TIME;
            }
        });
        stored.memoryBytes = 4 << 20;
        Random random = new Random(1);
        Node coarse = TestNodes.random(random, 3, 0, 0, 0, 5000, 5, TestNodes.Light.BOTH);
        coarse.dirty = true;
        stored.leaving(coarse);
        Node last = null;
        for (int i = 0; dropped.size() < 3; i++) {
            last = TestNodes.random(random, 0, i, 0, 0, 5000, 5, TestNodes.Light.BOTH);
            last.dirty = true;
            stored.leaving(last);
        }
        assertEquals(List.of(Node.key(0, 0, 0, 0), Node.key(0, 1, 0, 0), Node.key(0, 2, 0, 0)), dropped);
        assertTrue(stored.waitingBytes() <= stored.memoryBytes);
        TestNodes.assertSame(coarse, stored.load(coarse.key));
        TestNodes.assertSame(last, stored.load(last.key));
        assertFalse(stored.nothingWaits());
    }
}
