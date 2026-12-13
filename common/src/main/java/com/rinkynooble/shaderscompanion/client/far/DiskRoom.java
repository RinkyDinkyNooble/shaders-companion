package com.rinkynooble.shaderscompanion.client.far;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.LongSupplier;

/**
 * Whether more far terrain may be fetched into a store, from a server or from the world's saved chunks: up to a size it
 * shares with other stores, and only while the disk has room to spare. What the player sees is stored all the same.
 * Worker thread only.
 */
final class DiskRoom {
    /** Fetching pauses below this much free space, and goes on once there is {@link #ENOUGH}. */
    static final long LOW = 2L << 30;
    static final long ENOUGH = 3L << 30;
    /** The reason that ends by itself once the disk has room again. */
    static final String NEARLY_FULL = "the disk has less than 2 GB free";
    private static final long CHECK_NANOS = 30_000_000_000L;

    private final Path folder;
    private final LongSupplier capBytes;
    private final long otherBytes;
    private final String atCap;
    private boolean low;
    private boolean checked;
    private long checkedAt;

    /**
     * {@code capBytes}: the size, asked each time (the player may change it); {@code otherBytes}: what the stores take that
     * share it with the one in {@code folder}; {@code atCap} says that it is reached.
     */
    DiskRoom(Path folder, LongSupplier capBytes, long otherBytes, String atCap) {
        this.folder = folder;
        this.capBytes = capBytes;
        this.otherBytes = otherBytes;
        this.atCap = atCap;
    }

    /** Why nothing more is to be fetched into the store, which takes this much now; null while there is room. */
    String full(long storeBytes, long now) {
        long cap = capBytes.getAsLong();
        if (otherBytes + storeBytes >= cap) {
            return String.format("%s (%d MB)", atCap, cap >> 20);
        }
        if (!checked || now - checkedAt > CHECK_NANOS) {
            checked = true;
            checkedAt = now;
            try {
                low = Files.getFileStore(folder).getUsableSpace() < (low ? ENOUGH : LOW);
            } catch (IOException | RuntimeException e) {
                low = false;
            }
        }
        return low ? NEARLY_FULL : null;
    }
}
