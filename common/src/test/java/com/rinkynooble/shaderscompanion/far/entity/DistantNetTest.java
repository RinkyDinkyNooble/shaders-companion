package com.rinkynooble.shaderscompanion.far.entity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Entry;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Item;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Place;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Step;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet.Who;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

/** The distant entities messages: what is written is read, and nothing past a limit is. */
class DistantNetTest {
    private static FriendlyByteBuf buf() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    private static Step sent(Step step) {
        FriendlyByteBuf buf = buf();
        step.write(buf);
        Step read = Step.read(buf);
        assertEquals(0, buf.readableBytes(), "all of it was read");
        return read;
    }

    @Test
    void anEntityArrivesWhole() {
        UUID uuid = new UUID(3, 4);
        Place place = Place.of(-29_999_999.5, -63.25, 1234.03125, 181.0F, -89.0F, 45.0F, 7, 15, true);
        byte[][] gear = new byte[DistantNet.SLOTS][];
        gear[1] = new byte[]{1, 2, 3};
        gear[5] = new byte[0];
        Entry entry = new Entry(77, new Who(uuid, 12), 8, place, 78, 3, 0b1000_0000_0000_0000_0000_0000_0000_0101, new float[]{1.5F, -2.0F, 9.0F}, gear,
                List.of(new Item(0, new byte[]{0}), new Item(254, new byte[]{5, 6})));
        Step step = sent(new Step(9, 123456, new int[]{4, 5}, List.of(entry)));
        assertEquals(9, step.epoch());
        assertEquals(123456, step.tick());
        assertArrayEquals(new int[]{4, 5}, step.gone());
        Entry read = step.entries().get(0);
        assertEquals(entry.who(), read.who());
        assertEquals(place, read.place());
        assertEquals(-29_999_999.5, read.place().x() / 32.0);
        assertEquals(15, read.place().light() >> 4 & 15);
        assertEquals(78, read.vehicle());
        assertEquals(3, read.seat());
        assertEquals(entry.partMask(), read.partMask());
        assertArrayEquals(entry.parts(), read.parts());
        assertNull(read.gear()[0]);
        assertArrayEquals(gear[1], read.gear()[1]);
        assertEquals(0, read.gear()[5].length);
        assertEquals(254, read.items().get(1).id());
        assertArrayEquals(new byte[]{5, 6}, read.items().get(1).value());
    }

    @Test
    void whatDidntChangeIsNotSent() {
        Entry entry = new Entry(77, null, 2, Place.of(1, 2, 3, 0, 0, 0, 0, 15, false), DistantNet.SAME, 0, 0, new float[0], null, List.of());
        Entry read = sent(new Step(1, 1, new int[0], List.of(entry))).entries().get(0);
        assertNull(read.who());
        assertNull(read.gear());
        assertEquals(DistantNet.SAME, read.vehicle());
        assertTrue(read.items().isEmpty());
        FriendlyByteBuf buf = buf();
        new Step(1, 1, new int[0], List.of(entry)).write(buf);
        assertTrue(buf.readableBytes() < 25, "a moving entity's step takes " + buf.readableBytes() + " bytes");
        // Stepping off a vehicle is a change
        Entry off = new Entry(77, null, 2, null, DistantNet.NONE, 0, 0, new float[0], null, List.of());
        assertEquals(DistantNet.NONE, sent(new Step(1, 1, new int[0], List.of(off))).entries().get(0).vehicle());
    }

    @Test
    void whatIsPastALimitIsNotRead() {
        refuse(buf -> {
            step(buf);
            buf.writeVarInt(DistantNet.MAX_GONE + 1);
        });
        refuse(buf -> {
            step(buf);
            buf.writeVarInt(-1);
        });
        refuse(buf -> {
            step(buf);
            buf.writeVarInt(0);
            buf.writeVarInt(DistantNet.MAX_ENTRIES + 1);
        });
        refuse(buf -> {
            entry(buf, 16, 1);
            buf.writeByte(1);
            buf.writeByteArray(new byte[DistantNet.MAX_GEAR_BYTES + 1]);
        });
        refuse(buf -> {
            entry(buf, 32, 1);
            buf.writeByte(1);
            buf.writeByte(0);
            buf.writeByteArray(new byte[DistantNet.MAX_ITEM_BYTES + 1]);
        });
        refuse(buf -> entry(buf, 0, 0));
        refuse(buf -> entry(buf, 0, DistantNet.MAX_INTERVAL + 1));
        refuse(buf -> {
            step(buf);
            buf.writeBytes(new byte[DistantNet.MAX_STEP_BYTES]);
        });
        FriendlyByteBuf far = buf();
        new DistantNet.Reply(1, 1, true, DistantNet.MAX_RANGE + 1, 0).write(far);
        assertThrows(RuntimeException.class, () -> DistantNet.Reply.read(far));
    }

    @Test
    void anAngleThatIsNoNumberIsNone() {
        Entry entry = new Entry(1, null, 1, null, DistantNet.SAME, 0, 0b11, new float[]{Float.NaN, Float.POSITIVE_INFINITY}, null, List.of());
        assertArrayEquals(new float[]{0.0F, 0.0F}, sent(new Step(1, 1, new int[0], List.of(entry))).entries().get(0).parts());
    }

    private static void step(FriendlyByteBuf buf) {
        buf.writeVarInt(1);
        buf.writeVarInt(1);
    }

    private static void entry(FriendlyByteBuf buf, int has, int interval) {
        step(buf);
        buf.writeVarInt(0);
        buf.writeVarInt(1);
        buf.writeVarInt(7);
        buf.writeByte(has);
        buf.writeByte(interval);
    }

    private static void refuse(Consumer<FriendlyByteBuf> writer) {
        FriendlyByteBuf buf = buf();
        writer.accept(buf);
        assertThrows(RuntimeException.class, () -> Step.read(buf));
    }
}
