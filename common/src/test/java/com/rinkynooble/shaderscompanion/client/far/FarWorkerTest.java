package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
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
