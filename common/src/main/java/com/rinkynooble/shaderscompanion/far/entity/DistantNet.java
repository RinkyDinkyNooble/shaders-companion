package com.rinkynooble.shaderscompanion.far.entity;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import io.netty.handler.codec.DecoderException;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.network.FriendlyByteBuf;

/**
 * The distant entities channel ({@code shaderscompanion:entities}) between a server with the mod and its players' clients
 * (README "Servers"). The server says hello whenever a player enters a level ({@link Hello}); a client that wants to see
 * distant entities replies with how far, and from how near on ({@link Reply}), and again whenever that changes; from then
 * on the server sends steps ({@link Step}): which entities are no longer shown, and what changed about the others.
 * <p>
 * The channel is optional on both sides, so a game with or without the mod can always join; versions are agreed in the
 * hello ({@link #PROTOCOL}), and a side that doesn't speak the other's stays silent. Every count and length is checked
 * before anything is allocated; a message that breaks a limit throws while decoding. Each message carries the hello's
 * epoch: anything from an earlier level is ignored.
 */
public final class DistantNet {
    /** The protocol this build speaks. */
    public static final int PROTOCOL = 1;
    /** The farthest anyone may ask for or offer, in blocks. */
    public static final int MAX_RANGE = 8192;
    /** Most entities in one step, and most ids it says are gone. */
    public static final int MAX_ENTRIES = 64;
    public static final int MAX_GONE = 1024;
    /** Most bytes of one step (Minecraft's limit for a custom payload is 1 MiB); the server starts another before it. */
    public static final int MAX_STEP_BYTES = 768 << 10;
    /** A synced data item, as Minecraft encodes its value, and how many an entity has at most. */
    public static final int MAX_ITEM_BYTES = 8192;
    public static final int MAX_ITEMS = 255;
    /** What an entity wears and holds: Minecraft's six equipment slots, each an encoded item stack. */
    public static final int SLOTS = 6;
    public static final int MAX_GEAR_BYTES = 2048;
    /** Most moving parts of an entity ({@link EntityParts}). */
    public static final int MAX_PARTS = 32;
    /** Most ticks between two places of an entity. */
    public static final int MAX_INTERVAL = 40;
    /** Places are sent in this many parts of a block. */
    public static final int SCALE = 32;
    /** {@link Entry#vehicle}: unchanged, and riding nothing. */
    public static final int SAME = -2;
    public static final int NONE = -1;

    private static final int NEW = 1;
    private static final int PLACE = 2;
    private static final int RIDING = 4;
    private static final int PARTS = 8;
    private static final int GEAR = 16;
    private static final int ITEMS = 32;

    /** One message on the channel. */
    public interface Message {
        /** The hello it belongs to. */
        int epoch();

        void write(FriendlyByteBuf buf);
    }

    /** What a loader's channel needs to know of a kind of message. */
    public record Kind<T extends Message>(Class<T> type, Function<FriendlyByteBuf, T> read, boolean toServer) {
    }

    /** The messages: each one's place here is its number on the wire. */
    public static final List<Kind<?>> KINDS = List.of(new Kind<>(Hello.class, Hello::read, false), new Kind<>(Reply.class, Reply::read, true),
            new Kind<>(Step.class, Step::read, false));

    /** The client's handlers (main thread; null where there are none). */
    public interface ClientSide {
        void hello(Hello message);

        void step(Step message);
    }

    public static volatile ClientSide client;

    private DistantNet() {
    }

    /** A message arrived at the client (main thread). A failure is logged, never thrown into the connection. */
    public static void toClient(Message message) {
        ClientSide handler = client;
        if (handler == null) {
            return;
        }
        try {
            if (message instanceof Hello hello) {
                handler.hello(hello);
            } else if (message instanceof Step step) {
                handler.step(step);
            }
        } catch (RuntimeException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion distant entities: a message failed", e);
        }
    }

    // Bounded reads

    private static int checked(int value, int min, int max) {
        if (value < min || value > max) {
            throw new DecoderException("distant entities message value " + value + " outside " + min + ".." + max);
        }
        return value;
    }

    // The messages

    /**
     * Server to client, whenever the player enters a level or what is shown there changes: the protocol the server speaks,
     * whether it shows distant entities in this level, and how far at most (blocks).
     */
    public record Hello(int protocol, int epoch, boolean shows, int maxRange) implements Message {
        @Override
        public void write(FriendlyByteBuf buf) {
            buf.writeVarInt(this.protocol);
            buf.writeVarInt(this.epoch);
            buf.writeBoolean(this.shows);
            buf.writeVarInt(this.maxRange);
        }

        static Hello read(FriendlyByteBuf buf) {
            return new Hello(buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), checked(buf.readVarInt(), 0, MAX_RANGE));
        }
    }

    /**
     * Client to server: whether it wants distant entities, out to how many blocks, and the radius of its chunk terrain,
     * past which the game doesn't draw an entity even if it has it.
     */
    public record Reply(int protocol, int epoch, boolean accept, int range, int near) implements Message {
        @Override
        public void write(FriendlyByteBuf buf) {
            buf.writeVarInt(this.protocol);
            buf.writeVarInt(this.epoch);
            buf.writeBoolean(this.accept);
            buf.writeVarInt(this.range);
            buf.writeVarInt(this.near);
        }

        static Reply read(FriendlyByteBuf buf) {
            return new Reply(buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), checked(buf.readVarInt(), 0, MAX_RANGE), checked(buf.readVarInt(), 0, MAX_RANGE));
        }
    }

    /** Server to client: at this tick of the server, these entities are no longer shown, and this changed about others. */
    public record Step(int epoch, int tick, int[] gone, List<Entry> entries) implements Message {
        @Override
        public void write(FriendlyByteBuf buf) {
            buf.writeVarInt(this.epoch);
            buf.writeVarInt(this.tick);
            buf.writeVarInt(this.gone.length);
            for (int id : this.gone) {
                buf.writeVarInt(id);
            }
            buf.writeVarInt(this.entries.size());
            for (Entry entry : this.entries) {
                entry.write(buf);
            }
        }

        static Step read(FriendlyByteBuf buf) {
            checked(buf.readableBytes(), 0, MAX_STEP_BYTES);
            int epoch = buf.readVarInt();
            int tick = buf.readVarInt();
            int[] gone = new int[checked(buf.readVarInt(), 0, MAX_GONE)];
            for (int i = 0; i < gone.length; i++) {
                gone[i] = buf.readVarInt();
            }
            Entry[] entries = new Entry[checked(buf.readVarInt(), 0, MAX_ENTRIES)];
            for (int i = 0; i < entries.length; i++) {
                entries[i] = Entry.read(buf);
            }
            return new Step(epoch, tick, gone, List.of(entries));
        }
    }

    /** Who an entity is: its UUID and its type's number in the registry both sides share. */
    public record Who(UUID uuid, int type) {
    }

    /**
     * Where an entity is and how it stands.
     *
     * @param x        in {@link #SCALE}ths of a block, like y and z
     * @param yaw      where it faces, in 256ths of a turn, like the next two
     * @param pitch    how far down it looks
     * @param head     where its head faces
     * @param light    the light at its eyes: block light in the low four bits, sky light in the high ones
     * @param grounded whether it, or what it rides, stands on the ground
     */
    public record Place(int x, int y, int z, byte yaw, byte pitch, byte head, byte light, boolean grounded) {
        public static Place of(double x, double y, double z, float yaw, float pitch, float head, int blockLight, int skyLight, boolean grounded) {
            return new Place((int) Math.round(x * SCALE), (int) Math.round(y * SCALE), (int) Math.round(z * SCALE), angle(yaw), angle(pitch), angle(head),
                    (byte) (blockLight & 15 | (skyLight & 15) << 4), grounded);
        }

        public static byte angle(float degrees) {
            return (byte) Math.round(degrees * 256.0F / 360.0F);
        }

        public static float degrees(byte angle) {
            return angle * 360.0F / 256.0F;
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeInt(this.x);
            buf.writeInt(this.z);
            buf.writeVarInt(this.y << 1 ^ this.y >> 31);
            buf.writeByte(this.yaw);
            buf.writeByte(this.pitch);
            buf.writeByte(this.head);
            buf.writeByte(this.light);
            buf.writeBoolean(this.grounded);
        }

        private static Place read(FriendlyByteBuf buf) {
            int x = buf.readInt();
            int z = buf.readInt();
            int y = buf.readVarInt();
            return new Place(x, y >>> 1 ^ -(y & 1), z, buf.readByte(), buf.readByte(), buf.readByte(), buf.readByte(), buf.readBoolean());
        }
    }

    /**
     * What changed about an entity since the player was last sent it; everything, for one that is new to them.
     *
     * @param id       the entity's id, as the game itself has it
     * @param who      only when it is new to the player, else null
     * @param interval the ticks between two places of it at this distance
     * @param place    null while it hasn't moved
     * @param vehicle  the id of what it rides, {@link #NONE} or {@link #SAME}
     * @param seat     its place in that vehicle ({@link EntityParts#seat}), 0 when it says nothing
     * @param partMask which of its {@link EntityParts} changed, a bit each
     * @param parts    those, in the bits' order
     * @param gear     per slot the encoded item stack (empty for none), null for an unchanged one; or null when none changed
     * @param items    synced data items that changed
     */
    public record Entry(int id, Who who, int interval, Place place, int vehicle, int seat, int partMask, float[] parts, byte[][] gear, List<Item> items) {
        /** About how many bytes it takes on the wire. */
        public int size() {
            int size = 5 + (this.who != null ? 18 : 0) + (this.place != null ? 16 : 0) + (this.vehicle != SAME ? 4 : 0) + (this.partMask != 0 ? 4 + 4 * this.parts.length : 0);
            if (this.gear != null) {
                for (byte[] stack : this.gear) {
                    size += stack == null ? 0 : stack.length + 2;
                }
            }
            for (Item item : this.items) {
                size += item.value().length + 3;
            }
            return size;
        }

        /** Whether there is anything to tell. */
        public boolean empty() {
            return this.who == null && this.place == null && this.vehicle == SAME && this.partMask == 0 && this.gear == null && this.items.isEmpty();
        }

        private void write(FriendlyByteBuf buf) {
            buf.writeVarInt(this.id);
            buf.writeByte((this.who != null ? NEW : 0) | (this.place != null ? PLACE : 0) | (this.vehicle != SAME ? RIDING : 0) | (this.partMask != 0 ? PARTS : 0)
                    | (this.gear != null ? GEAR : 0) | (this.items.isEmpty() ? 0 : ITEMS));
            buf.writeByte(this.interval);
            if (this.who != null) {
                buf.writeUUID(this.who.uuid());
                buf.writeVarInt(this.who.type());
            }
            if (this.place != null) {
                this.place.write(buf);
            }
            if (this.vehicle != SAME) {
                buf.writeVarInt(this.vehicle + 1);
                buf.writeByte(this.seat);
            }
            if (this.partMask != 0) {
                buf.writeInt(this.partMask);
                for (float part : this.parts) {
                    buf.writeFloat(part);
                }
            }
            if (this.gear != null) {
                int slots = 0;
                for (int slot = 0; slot < SLOTS; slot++) {
                    slots |= this.gear[slot] != null ? 1 << slot : 0;
                }
                buf.writeByte(slots);
                for (byte[] stack : this.gear) {
                    if (stack != null) {
                        buf.writeByteArray(stack);
                    }
                }
            }
            if (!this.items.isEmpty()) {
                buf.writeByte(this.items.size());
                for (Item item : this.items) {
                    buf.writeByte(item.id());
                    buf.writeByteArray(item.value());
                }
            }
        }

        private static Entry read(FriendlyByteBuf buf) {
            int id = buf.readVarInt();
            int has = buf.readUnsignedByte();
            int interval = checked(buf.readUnsignedByte(), 1, MAX_INTERVAL);
            Who who = (has & NEW) != 0 ? new Who(buf.readUUID(), buf.readVarInt()) : null;
            Place place = (has & PLACE) != 0 ? Place.read(buf) : null;
            int vehicle = SAME;
            int seat = 0;
            if ((has & RIDING) != 0) {
                vehicle = buf.readVarInt() - 1;
                seat = buf.readUnsignedByte();
            }
            int mask = (has & PARTS) != 0 ? buf.readInt() : 0;
            float[] parts = new float[Integer.bitCount(mask)];
            for (int i = 0; i < parts.length; i++) {
                float part = buf.readFloat();
                parts[i] = Float.isFinite(part) ? part : 0.0F;
            }
            byte[][] gear = null;
            if ((has & GEAR) != 0) {
                gear = new byte[SLOTS][];
                int slots = buf.readUnsignedByte();
                for (int slot = 0; slot < SLOTS; slot++) {
                    if ((slots >> slot & 1) != 0) {
                        gear[slot] = buf.readByteArray(MAX_GEAR_BYTES);
                    }
                }
            }
            Item[] items = new Item[(has & ITEMS) != 0 ? buf.readUnsignedByte() : 0];
            for (int i = 0; i < items.length; i++) {
                items[i] = new Item(buf.readUnsignedByte(), buf.readByteArray(MAX_ITEM_BYTES));
            }
            return new Entry(id, who, interval, place, vehicle, seat, mask, parts, gear, List.of(items));
        }
    }

    /** A synced data item: its number, and its serializer's number and value as Minecraft encodes them. */
    public record Item(int id, byte[] value) {
    }
}
