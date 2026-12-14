package com.rinkynooble.shaderscompanion.client.view;

/**
 * How many tiles side by side the mirror views' textures hold ({@link MirrorView}): one for each plane mirrored now. A tile
 * more comes at once, and they go one by one, each when it wasn't needed for a while: a plane that comes and goes then
 * doesn't make the textures anew each time.
 */
final class TileCount {
    /** The last tile is kept for this long after it was last needed. */
    static final long KEEP_NANOS = 10_000_000_000L;

    private int tiles;
    private long needed;

    /** The tiles this frame, for this many planes; times are {@link System#nanoTime}'s. */
    int forPlanes(int planes, long now) {
        if (planes >= this.tiles) {
            this.tiles = planes;
            this.needed = now;
        } else if (now - this.needed > KEEP_NANOS) {
            this.tiles--;
            this.needed = now;
        }
        return this.tiles;
    }

    /** The textures were freed. */
    void clear() {
        this.tiles = 0;
    }
}
