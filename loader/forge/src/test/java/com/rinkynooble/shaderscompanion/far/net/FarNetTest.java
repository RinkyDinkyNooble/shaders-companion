package com.rinkynooble.shaderscompanion.far.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

/** The far terrain messages, and the limits they are read with. */
class FarNetTest {
    private static FriendlyByteBuf buffer() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    @Test
    void anOfferComesBackAsItWas() {
        long[] chunks = {ChunkPos.asLong(0, 0), ChunkPos.asLong(-5, 7), ChunkPos.asLong(1_800_000, -1_800_000)};
        int[] stamps = {1, Integer.MAX_VALUE, -3};
        FriendlyByteBuf buf = buffer();
        new FarNet.Offer(3, 9, chunks, stamps).write(buf);
        FarNet.Offer read = FarNet.Offer.read(buf);
        assertArrayEquals(chunks, read.chunks());
        assertArrayEquals(stamps, read.stamps());
        assertEquals(0, buf.readableBytes());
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
