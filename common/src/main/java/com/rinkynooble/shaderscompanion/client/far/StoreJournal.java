package com.rinkynooble.shaderscompanion.client.far;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * What a far store's region files don't say by themselves, kept beside them in {@code journal.bin} and written with
 * every batch:
 * <ul>
 * <li>{@code unfinished}: per coarser node, the octants (bit = octant) whose child is stored with a change that the
 * node's own stored copy doesn't have yet. A game that ends without closing the store leaves them so, and no section
 * counts as changed there any more: the store finishes them when it opens.</li>
 * <li>{@code worldTime}: the world's game time when the store was last written ({@link #NO_TIME}: not known). A world
 * with an earlier one was put back to an earlier copy.</li>
 * </ul>
 * The file: "SCJ1", the time, the count, then per node its key and octants.
 */
record StoreJournal(long worldTime, Long2ByteMap unfinished) {
    static final String FILE = "journal.bin";
    static final long NO_TIME = Long.MIN_VALUE;
    private static final int MAGIC = 0x53434A31;
    private static final int HEADER = 16;
    private static final int ENTRY = 9;

    /** The journal in a store's folder; an empty one when there is none or it is damaged. */
    static StoreJournal read(Path folder) {
        Long2ByteOpenHashMap unfinished = new Long2ByteOpenHashMap();
        Path path = folder.resolve(FILE);
        if (!Files.exists(path)) {
            return new StoreJournal(NO_TIME, unfinished);
        }
        try {
            ByteBuffer in = ByteBuffer.wrap(Files.readAllBytes(path));
            if (in.remaining() >= HEADER && in.getInt() == MAGIC) {
                long worldTime = in.getLong();
                int count = in.getInt();
                if (count == in.remaining() / ENTRY) {
                    for (int i = 0; i < count; i++) {
                        unfinished.put(in.getLong(), in.get());
                    }
                    return new StoreJournal(worldTime, unfinished);
                }
            }
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: {} is damaged and left out", path);
        } catch (IOException e) {
            ShadersCompanion.LOGGER.warn("Shaders Companion far store: {} can't be read and is left out", path, e);
        }
        return new StoreJournal(NO_TIME, unfinished);
    }

    /** Writes it: to a new file, forced to the disk, then moved over the old one. */
    void write(Path folder) throws IOException {
        ByteBuffer out = ByteBuffer.allocate(HEADER + unfinished.size() * ENTRY);
        out.putInt(MAGIC).putLong(worldTime).putInt(unfinished.size());
        for (Long2ByteMap.Entry entry : unfinished.long2ByteEntrySet()) {
            out.putLong(entry.getLongKey()).put(entry.getByteValue());
        }
        out.flip();
        Path temporary = folder.resolve(FILE + ".tmp");
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            while (out.hasRemaining()) {
                channel.write(out);
            }
            channel.force(true);
        }
        Files.move(temporary, folder.resolve(FILE), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** Adds octants to those of a node. */
    static void add(Long2ByteMap unfinished, long key, int octants) {
        if (octants != 0) {
            unfinished.put(key, (byte) (unfinished.get(key) | octants));
        }
    }
}
