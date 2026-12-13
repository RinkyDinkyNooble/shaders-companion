package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.ColumnWire;
import com.rinkynooble.shaderscompanion.far.net.FarNet;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What a player's game takes of the far terrain a server offers. */
class FarFeedTest {
    private static final int EPOCH = 3;

    @TempDir
    Path folder;
    private TestStore store;
    private final AtomicLong cap = new AtomicLong(1L << 30);
    private FarFeed feed;

    @BeforeEach
    void open() {
        store = new TestStore(folder);
        feed = new FarFeed(EPOCH, new ColumnWire.Expect(TestStore.MIN_Y >> 4, TestStore.SECTIONS, TestStore.BIOMES), new DiskRoom(folder, cap::get, 0, "the cap"));
    }

    /** Offers the chunks along x, each saved at 1000 and its number, to a player at chunk 0, 0 with a radius of 20. */
    private FarNet.Want offer(int... chunks) {
        long[] columns = new long[chunks.length];
        int[] stamps = new int[chunks.length];
        for (int i = 0; i < chunks.length; i++) {
            columns[i] = Node.columnKey(chunks[i], 0);
            stamps[i] = 1000 + chunks[i];
        }
        return feed.offer(store.nodes, new FarNet.Offer(EPOCH, 7, columns, stamps), 0, 0, 20, store.now);
    }

    /** A column of air (without Forge's game, Forge's blocks have no number to be sent by). */
    private static byte[] packed(int chunk) {
        return new TestWorld().pack(List.of(TestStore.section(chunk, 2, 0, null, 0)), false);
    }

    private void arrives(int chunk, int stamp, byte[] data) {
        feed.column(store.nodes, new FarNet.Column(EPOCH, chunk, 0, stamp, data), store.now);
    }

    private BlockState at(int chunk) {
        return store.at(0, chunk * 16 + 3, 35, 3);
    }

    @Test
    void whatTheStoreLacksIsWanted() {
        store.nodes.markServed(Node.columnKey(2, 0), 1002);
        store.nodes.markServed(Node.columnKey(3, 0), 500);
        store.ingest(TestStore.section(4, 2, 0, Blocks.DIRT, 1, true));
        // Nothing known; the same save; an older one; on screen; too far away
        FarNet.Want want = offer(1, 2, 3, 4, 40);
        assertEquals(7, want.id());
        assertArrayEquals(new long[]{0b00101}, want.bits());
    }

    @Test
    void whatWasAskedForIsStoredOnce() {
        offer(1, 2);
        arrives(1, 1001, packed(1));
        assertEquals(Blocks.AIR.defaultBlockState(), at(1));
        assertEquals(1001, store.nodes.servedAt.get(Node.columnKey(1, 0)));
        // Not complete on the server: not asked for before it is saved again
        arrives(2, 1002, new byte[0]);
        assertArrayEquals(new long[1], offer(1, 2).bits());
        // Never asked for
        arrives(1, 1001, packed(1));
        arrives(9, 1009, packed(9));
        assertNull(at(9));
        assertEquals(2, feed.unasked);
    }

    @Test
    void brokenColumnsAndThoseOnScreenAreLeftOut() {
        offer(1, 2);
        arrives(1, 1001, new byte[]{1, 2, 3});
        assertEquals(1, feed.rejected);
        assertNull(at(1));
        assertFalse(store.nodes.servedAt.containsKey(Node.columnKey(1, 0)));
        store.ingest(TestStore.section(2, 2, 0, Blocks.DIRT, 1, true));
        arrives(2, 1002, packed(2));
        assertEquals(Blocks.DIRT.defaultBlockState(), at(2));
    }

    @Test
    void nothingMoreIsWantedWhenTheDiskIsFull() {
        assertNull(feed.stopNow(store.nodes, store.now));
        offer(1);
        cap.set(0);
        assertArrayEquals(new long[1], offer(2, 3).bits());
        assertTrue(feed.stopNow(store.nodes, store.now).startsWith("the cap"));
        assertNull(feed.stopNow(store.nodes, store.now), "the server is told once");
        // What was on its way is taken
        arrives(1, 1001, packed(1));
        assertNotNull(at(1));
        cap.set(1L << 30);
        assertNull(feed.full(store.nodes, store.now));
    }
}
