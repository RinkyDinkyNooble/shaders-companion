package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.rinkynooble.shaderscompanion.compat.Nbt;
import com.rinkynooble.shaderscompanion.far.CapturedSection;
import com.rinkynooble.shaderscompanion.far.ChunkSource;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FarImportTest {
    /** Saved chunks of one section each, and what goes wrong with some of them. */
    private static final class World implements ChunkSource {
        private record Chunk(Block block, int written) {
        }

        final Map<Long, Chunk> chunks = new TreeMap<>();
        Status status = Status.COMPLETE;

        void save(int x, int z, Block block, int written) {
            chunks.put(Node.columnKey(x, z), new Chunk(block, written));
        }

        @Override
        public LongOpenHashSet regions() {
            LongOpenHashSet regions = new LongOpenHashSet();
            chunks.keySet().forEach(chunk -> regions.add(Node.columnKey((int) (long) chunk >> 5, (int) (chunk >> 32) >> 5)));
            return regions;
        }

        @Override
        public void stamps(int centerX, int centerZ, int radius, StampSink sink) {
            chunks.forEach((pos, chunk) -> sink.accept(pos, chunk.written));
        }

        @Override
        public CompletableFuture<Optional<CompoundTag>> read(long chunk) {
            if (!chunks.containsKey(chunk)) {
                return CompletableFuture.completedFuture(Optional.empty());
            }
            CompoundTag tag = new CompoundTag();
            tag.putString("pos", Long.toString(chunk));
            return CompletableFuture.completedFuture(Optional.of(tag));
        }

        private Chunk saved(CompoundTag tag) {
            return chunks.get(Long.parseLong(Nbt.text(tag, "pos")));
        }

        @Override
        public CompoundTag upgraded(CompoundTag tag) {
            if (saved(tag).block == Blocks.BEDROCK) {
                throw new IllegalStateException("a data fixer that fails");
            }
            return tag;
        }

        @Override
        public Status check(CompoundTag tag) {
            return status;
        }

        @Override
        public boolean unlit() {
            return status == Status.NOT_LIT;
        }

        @Override
        public List<CapturedSection> decode(CompoundTag chunk, int chunkX, int chunkZ, int generation, int[] errors) {
            Block block = saved(chunk).block;
            CapturedSection section = TestStore.section(chunkX, 2, chunkZ, block, 1);
            if (block == Blocks.BARRIER) {
                section.indices[4000] = 99;
            }
            return List.of(section, TestStore.section(chunkX, 3, chunkZ, null, 0));
        }
    }

    @TempDir
    Path folder;
    private final World world = new World();
    private TestStore store;

    @BeforeEach
    void open() {
        store = new TestStore(folder);
    }

    /** Runs an import until nothing is left of it, and returns it. */
    private FarImport run(FarImport auto) {
        Queue<FarImport.Loaded> arrived = new ArrayDeque<>();
        while (auto.hasRoom(store.nodes, store.now) && auto.waiting() > 0) {
            auto.pump(arrived::add);
            while (!arrived.isEmpty()) {
                auto.accept(arrived.remove(), store.nodes, store.now);
            }
        }
        return auto;
    }

    private FarImport join() throws IOException {
        return join(null);
    }

    private FarImport join(DiskRoom room) throws IOException {
        FarImport auto = new FarImport(world, room, 0, 0, 64, 1, true);
        auto.planSaved(store.nodes);
        return run(auto);
    }

    private BlockState at(int chunkX, int chunkZ) {
        return store.at(0, chunkX * 16 + 3, 35, chunkZ * 16 + 3);
    }

    @Test
    void aChunkIsReadOnceUntilItIsSavedAgain() throws IOException {
        int now = (int) (System.currentTimeMillis() / 1000);
        world.save(0, 0, Blocks.STONE, now - 500);
        world.save(5, -7, Blocks.STONE, now - 500);
        assertEquals(2, join().complete);
        store.pass(20);
        store.reopen();
        assertEquals(0, join().total());
        world.save(5, -7, Blocks.DIRT, now + 10);
        assertEquals(1, join().complete);
        assertNotNull(at(0, 0));
    }

    @Test
    void oneBrokenChunkDoesntStopTheOthers() throws IOException {
        world.save(0, 0, Blocks.STONE, 100);
        world.save(1, 0, Blocks.BEDROCK, 100);
        world.save(2, 0, Blocks.BARRIER, 100);
        world.save(3, 0, Blocks.DIRT, 100);
        FarImport auto = join();
        assertEquals(3, auto.complete);
        assertEquals(1, auto.failed);
        assertEquals(1, store.nodes.sectionsBroken);
        assertNotNull(at(0, 0));
        assertNotNull(at(3, 0));
        // The good half of a chunk with a broken section is there, and neither is read again before it is saved again
        store.assertStored(TestStore.section(2, 3, 0, null, 0));
        assertEquals(0, join().total());
    }

    /** The server saves a chunk while the world runs, and the auto import reads it. */
    private FarImport saved(FarImport auto, int x, int z, Block block, int seconds) {
        world.save(x, z, block, seconds);
        auto.add(Node.columnKey(x, z), seconds);
        return run(auto);
    }

    @Test
    void whatHappensAfterYouLeaveIsRead() throws IOException {
        int now = (int) (System.currentTimeMillis() / 1000);
        long column = Node.columnKey(4, 4);
        FarImport auto = join();
        // Shown, with a change the world hasn't saved yet
        store.ingest(TestStore.section(4, 2, 4, Blocks.DIRT, 1, true));
        saved(auto, 4, 4, Blocks.STONE, now);
        assertEquals(Blocks.DIRT.defaultBlockState(), at(4, 4));
        store.nodes.columnLeft(column, now + 100, true);
        // A save from before you left, read late
        saved(auto, 4, 4, Blocks.STONE, now + 50);
        assertEquals(Blocks.DIRT.defaultBlockState(), at(4, 4));
        assertEquals(now + 50, store.nodes.importedAt.get(column), "what is saved after that isn't marked as read");
        // Someone else builds there
        saved(auto, 4, 4, Blocks.GRANITE, now + 200);
        assertEquals(Blocks.GRANITE.defaultBlockState(), at(4, 4));
        assertEquals(2, auto.live);
    }

    @Test
    void aColumnThatLeftBeforeItWasCopiedWholeIsRead() throws IOException {
        int now = (int) (System.currentTimeMillis() / 1000);
        FarImport auto = join();
        store.ingest(TestStore.section(4, 2, 4, Blocks.DIRT, 1, true));
        saved(auto, 4, 4, Blocks.STONE, now);
        store.nodes.columnLeft(Node.columnKey(4, 4), now + 100, false);
        assertEquals(0, store.nodes.importedAt.get(Node.columnKey(4, 4)));
        saved(auto, 4, 4, Blocks.STONE, now);
        assertEquals(Blocks.STONE.defaultBlockState(), at(4, 4));
    }

    @Test
    void readingStopsAtTheCapAndGoesOnWhenThereIsRoom() throws IOException {
        for (int x = 0; x < 40; x++) {
            world.save(x, 0, Blocks.STONE, 100);
        }
        long cap = store.nodes.stored.disk.fileBytes + 1;
        FarImport auto = join(new DiskRoom(folder, cap, 0, "the test's cap"));
        assertEquals(40, auto.complete, "nothing is written yet");
        store.pass(20);
        world.save(50, 0, Blocks.STONE, 100);
        auto.add(Node.columnKey(50, 0), 100);
        assertFalse(auto.hasRoom(store.nodes, store.now));
        assertEquals("the test's cap (0 MB)", auto.full());
        assertEquals(0, auto.waiting());
        assertNull(at(50, 0));
        assertEquals(1, join().complete, "found again by the next join");
    }

    @Test
    void aWorldWithoutLightIsSaidOnce() throws IOException {
        world.save(0, 0, Blocks.STONE, 100);
        world.status = ChunkSource.Status.NOT_LIT;
        FarImport auto = join();
        assertEquals(1, auto.notLit);
        assertNotNull(auto.notice());
        assertNull(auto.notice());
    }
}
