package com.rinkynooble.shaderscompanion.client.far;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.function.LongPredicate;

/**
 * The chunk columns sections were copied from ({@link FarCapture}) that are still loaded, so that the store is told once
 * when one isn't any more ({@link SeenColumns}). The game doesn't send an unload event for every chunk it lets go (after
 * a teleport, or when the render distance shrinks), so they are looked up now and then. Main thread only.
 */
final class ShownColumns {
    /** Told about a column that isn't loaded any more: when it last was (seconds since 1970), and whether every change until then was copied. */
    interface Left {
        void left(long column, int seconds, boolean whole);
    }

    /** They are looked up this often, in nanoseconds. */
    static final long INTERVAL = 2_000_000_000L;
    private final Left sink;
    private final LongOpenHashSet shown = new LongOpenHashSet();
    private long lookedAt;
    /** When all of them were loaded for the last time anyone looked. */
    private int lookedSeconds;

    ShownColumns(Left sink, int seconds) {
        this.sink = sink;
        this.lookedSeconds = seconds;
    }

    /** A section of the column was copied. */
    void copied(long column) {
        shown.add(column);
    }

    /** The column is being let go now. */
    void left(long column, int seconds, boolean whole) {
        if (shown.remove(column)) {
            sink.left(column, seconds, whole);
        }
    }

    /** The column was found gone, with changes that weren't copied. */
    void gone(long column) {
        left(column, lookedSeconds, false);
    }

    /** Each frame: tells about the columns that aren't {@code loaded} any more; {@code whole}: whether all of a column's changes were copied. */
    void look(long now, int seconds, LongPredicate loaded, LongPredicate whole) {
        if (now - lookedAt < INTERVAL) {
            return;
        }
        for (LongIterator it = shown.iterator(); it.hasNext(); ) {
            long column = it.nextLong();
            if (!loaded.test(column)) {
                it.remove();
                sink.left(column, lookedSeconds, whole.test(column));
            }
        }
        lookedAt = now;
        lookedSeconds = seconds;
    }
}
