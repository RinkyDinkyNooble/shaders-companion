package com.rinkynooble.shaderscompanion.client.far;

/**
 * While a server has been told to stop because the disk is nearly full: looks now and then whether there is room again.
 * The main thread waits, the store's worker looks ({@link FarLink}).
 */
final class RoomWatch {
    /** It is looked this often, in nanoseconds. */
    static final long INTERVAL = 30_000_000_000L;
    private boolean waiting;
    private long lookedAt;
    private volatile boolean room;

    /** There is no room now: the waiting begins. */
    void start(long now) {
        waiting = true;
        lookedAt = now;
        room = false;
    }

    void stop() {
        waiting = false;
    }

    /** There is room (any thread). */
    void found() {
        room = true;
    }

    /** Each tick: true once, when there is room again. {@code look} has somebody look, who then says {@link #found}. */
    boolean over(long now, Runnable look) {
        if (!waiting) {
            return false;
        }
        if (room) {
            waiting = false;
            return true;
        }
        if (now - lookedAt > INTERVAL) {
            lookedAt = now;
            look.run();
        }
        return false;
    }
}
