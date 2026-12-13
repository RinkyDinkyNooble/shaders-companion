package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FarWorkerTest {
    private static <T> T get(CompletableFuture<T> future) throws Exception {
        return future.get(20, TimeUnit.SECONDS);
    }

    private static long sectionsStored(FarWorker worker) throws Exception {
        Long stored = get(worker.ask(store -> store.sectionsStored));
        return stored;
    }

    private static FarNodes memoryStore(int generation, FarWorker worker) {
        return new FarNodes(generation, new FarNodes.Place("test", "test", -64, 320, true, null, null), 16, new FarBlockFilter(List.of()), worker.messages::add);
    }

    @Test
    void aStoreThatFailsToCloseLetsGoOfItsFolder(@TempDir Path folder) throws Exception {
        FarWorker worker = new FarWorker();
        AtomicReference<Throwable> fails = new AtomicReference<>();
        // Asked for the journal, with every batch written
        LongSupplier worldTime = () -> {
            if (fails.get() instanceof Error e) {
                throw e;
            } else if (fails.get() instanceof RuntimeException e) {
                throw e;
            }
            return 0;
        };
        Supplier<FarNodes> open = () -> {
            fails.set(null);
            return new FarNodes(1, new FarNodes.Place("test", "test", -64, 320, true, folder, worldTime), 16, new FarBlockFilter(List.of()), worker.messages::add);
        };
        worker.post(w -> w.replaceStore(open));
        for (Throwable failure : new Throwable[]{new IllegalStateException("a test"), new AssertionError("a test")}) {
            worker.post(TestStore.section(0, 2, 0, Blocks.STONE, 1));
            assertEquals(1, sectionsStored(worker));
            worker.post(w -> {
                fails.set(failure);
                w.replaceStore(open);
            });
            assertNull(get(worker.ask(store -> store.diskError)), "the next store opens the same folder");
        }
        worker.post(w -> w.replaceStore(() -> null));
        assertNull(get(worker.ask(store -> store)));
    }

    /** Whether the store has a section at a chunk. */
    private static boolean stored(FarWorker worker, int chunkX) throws Exception {
        Boolean stored = get(worker.ask(store -> store.peek(Node.key(0, chunkX >> 1, 1, 0)) != null));
        return stored;
    }

    /** Asks until it has one; each question also has the worker go on with its work. */
    private static void awaitStored(FarWorker worker, int chunkX) throws Exception {
        long until = System.nanoTime() + 20_000_000_000L;
        while (!stored(worker, chunkX)) {
            assertTrue(System.nanoTime() < until, "chunk " + chunkX + " isn't read");
            Thread.sleep(5);
        }
    }

    @Test
    void theAutoImportFollowsThePlayerAndSaysWhenThereIsNoRoom(@TempDir Path folder) throws Exception {
        FarWorker worker = new FarWorker();
        TestWorld world = new TestWorld();
        AtomicLong cap = new AtomicLong(1L << 30);
        int now = (int) (System.currentTimeMillis() / 1000) - 100;
        world.save(0, 0, Blocks.STONE, now);
        world.save(200, 0, Blocks.STONE, now);
        for (int join = 0; join < 2; join++) {
            cap.set(1L << 30);
            worker.post(w -> w.replaceStore(() -> new FarNodes(1, new FarNodes.Place("test", "test", -64, 320, true, folder, null), 16, new FarBlockFilter(List.of()), w.messages::add)));
            worker.post(w -> w.startAutoImport(new FarImport(world, new DiskRoom(folder, cap::get, 0, "full"), 0, 0, 8, 1, true)));
            if (join == 0) {
                awaitStored(worker, 0);
                worker.post(w -> w.moveAutoImport(200, 0, 8, 1));
                awaitStored(worker, 200);
            }
            // The player makes the cap smaller, the world saves more, and the cap is raised again
            int chunk = join == 0 ? 2 : 204;
            worker.post(w -> w.moveAutoImport(chunk, 0, 8, 1));
            cap.set(0);
            world.save(chunk, 0, Blocks.DIRT, now);
            worker.post(w -> w.autoSaved(Node.columnKey(chunk, 0), now, 1));
            get(worker.ask(store -> store));
            assertFalse(stored(worker, chunk));
            cap.set(1L << 30);
            awaitStored(worker, chunk);
        }
        assertEquals(1, worker.messages.size(), () -> "said once, not on every join: " + worker.messages);
        worker.post(w -> w.replaceStore(() -> null));
        assertNull(get(worker.ask(store -> store)));
    }

    @Test
    void anErrorCostsOneStoreAndNothingThatWaits() throws Exception {
        FarWorker worker = new FarWorker();
        worker.post(w -> w.replaceStore(() -> memoryStore(1, w)));
        worker.post(TestStore.section(0, 2, 0, Blocks.STONE, 1));
        assertEquals(1, sectionsStored(worker));

        worker.post(w -> {
            throw new IllegalStateException("a test");
        });
        // Asked after it, before anyone could know, and answered: there is no store
        assertNull(get(worker.ask(store -> store)));
        // The next world's store opens
        worker.post(w -> w.replaceStore(() -> memoryStore(1, w)));
        worker.post(TestStore.section(0, 2, 0, Blocks.STONE, 1));
        assertEquals(1, sectionsStored(worker));
        worker.post(w -> w.replaceStore(() -> null));
        assertNull(get(worker.ask(store -> store)));
    }
}
