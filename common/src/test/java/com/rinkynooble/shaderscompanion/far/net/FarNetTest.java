package com.rinkynooble.shaderscompanion.far.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.compat.ChunkCoords;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

/** The far terrain messages, and the limits they are read with. */
class FarNetTest {
    private static FriendlyByteBuf buffer() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    @Test
    void anOfferComesBackAsItWas() {
        long[] chunks = {ChunkCoords.pack(0, 0), ChunkCoords.pack(-5, 7), ChunkCoords.pack(1_800_000, -1_800_000)};
        int[] stamps = {1, Integer.MAX_VALUE, -3};
        FriendlyByteBuf buf = buffer();
        new FarNet.Offer(3, 9, chunks, stamps).write(buf);
        FarNet.Offer read = FarNet.Offer.read(buf);
        assertArrayEquals(chunks, read.chunks());
        assertArrayEquals(stamps, read.stamps());
        assertEquals(0, buf.readableBytes());
    }

    /** The first byte says which message follows: servers and clients of other versions count on these numbers. */
    @Test
    void everyMessageKeepsItsNumberOnTheWire() {
        FarNet.Message[] messages = {new FarNet.Hello(1, 2, "world", true, 64, 512), new FarNet.Reply(1, 2, true, 32, 256, 1024), new FarNet.Offer(2, 1, new long[0], new int[0]),
                new FarNet.Want(2, 1, new long[]{5}), new FarNet.Column(2, 3, -4, 5, new byte[]{6}), new FarNet.Ack(2, 100), new FarNet.Stop(2, "full")};
        assertEquals(messages.length, FarNet.KINDS.size());
        for (int id = 0; id < messages.length; id++) {
            FriendlyByteBuf buf = buffer();
            FarNet.write(buf, messages[id]);
            assertEquals(id, buf.getByte(0));
            FarNet.Message read = FarNet.read(buf);
            assertEquals(messages[id].getClass(), read.getClass());
            assertEquals(2, read.epoch());
            assertEquals(0, buf.readableBytes());
        }
        assertThrows(RuntimeException.class, () -> FarNet.read(new FriendlyByteBuf(Unpooled.wrappedBuffer(new byte[]{7, 0, 0}))));
    }

    @Test
    void aWantPastItsBitsWantsNothing() {
        FarNet.Want want = new FarNet.Want(1, 1, new long[]{1});
        assertTrue(want.wants(0));
        assertFalse(want.wants(1) || want.wants(64) || want.wants(255));
    }

    @Test
    void aReasonCantBreakTheLogsLines() {
        FriendlyByteBuf buf = buffer();
        new FarNet.Stop(1, "full\n[12:00:00] fake\r" + (char) 0x2028 + (char) 0x1B + "[31m").write(buf);
        String reason = FarNet.Stop.read(buf).reason();
        assertTrue(reason.startsWith("full [12:00:00] fake"));
        assertTrue(reason.chars().noneMatch(c -> Character.isISOControl(c) || c == 0x2028));
    }

    @Test
    void countsPastTheLimitsAreRefused() {
        FriendlyByteBuf offer = buffer();
        offer.writeVarInt(1);
        offer.writeVarInt(1);
        offer.writeVarInt(FarNet.MAX_OFFER + 1);
        assertThrows(RuntimeException.class, () -> FarNet.Offer.read(offer));
        FriendlyByteBuf want = buffer();
        want.writeVarInt(1);
        want.writeVarInt(1);
        want.writeVarInt(Integer.MAX_VALUE);
        assertThrows(RuntimeException.class, () -> FarNet.Want.read(want));
        FriendlyByteBuf ack = buffer();
        ack.writeVarInt(1);
        ack.writeVarInt(-1);
        assertThrows(RuntimeException.class, () -> FarNet.Ack.read(ack));
        FriendlyByteBuf column = buffer();
        column.writeVarInt(1);
        column.writeInt(0);
        column.writeInt(0);
        column.writeInt(0);
        column.writeVarInt(FarNet.MAX_COLUMN_BYTES + 1);
        assertThrows(RuntimeException.class, () -> FarNet.Column.read(column));
    }
}
