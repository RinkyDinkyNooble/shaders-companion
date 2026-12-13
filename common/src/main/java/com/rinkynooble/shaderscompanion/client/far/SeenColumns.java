package com.rinkynooble.shaderscompanion.client.far;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/**
 * The chunk columns the client itself showed this session, and until when. What it showed is stored, and at least as new
 * as any copy the server saved until then (a saved copy can lack changes not saved yet), so such a copy is left alone. A
 * copy saved after the column left the client's view may hold what someone else did there since. Worker thread only.
 */
final class SeenColumns {
    private final LongOpenHashSet showing = new LongOpenHashSet();
    /** The columns shown earlier: when they were last seen loaded (seconds since 1970). */
    private final Long2IntOpenHashMap lastSeen = new Long2IntOpenHashMap();

    SeenColumns() {
        lastSeen.defaultReturnValue(Integer.MIN_VALUE);
    }

    /** A section of the column was copied from the client's world. */
    void show(long column) {
        if (showing.add(column)) {
            lastSeen.remove(column);
        }
    }

    /** The column isn't loaded any more and was last seen so then; {@code whole}: all its changes until then were copied. */
    void left(long column, int seconds, boolean whole) {
        showing.remove(column);
        if (whole) {
            lastSeen.put(column, seconds);
        } else {
            lastSeen.remove(column);
        }
    }

    boolean isShowing(long column) {
        return showing.contains(column);
    }

    /** Whether the column was shown at any time this session. */
    boolean shown(long column) {
        return showing.contains(column) || lastSeen.containsKey(column);
    }

    /** Whether a copy of the column saved at this time can hold something the client didn't show. */
    boolean canDiffer(long column, int savedAt) {
        return !showing.contains(column) && savedAt >= lastSeen.get(column);
    }
}
