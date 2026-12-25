package com.rinkynooble.shaderscompanion.client.world;

/**
 * The server's tick count as the client follows it: it runs on by a tick each client tick and is drawn toward the counts
 * that arrive, so that packets coming late or in a bunch, or a server that lags, don't make what is played by it jump.
 */
final class ServerClock {
    /** Farther off than this many ticks, it is set anew. */
    private static final double LOST = 20.0;
    private static final double PULL = 0.2;

    private double now;
    private boolean running;

    /** A message of the server's tick arrived. */
    void heard(int tick) {
        double off = tick - this.now;
        this.now = !this.running || Math.abs(off) > LOST ? tick : this.now + off * PULL;
        this.running = true;
    }

    /** A client tick passed. */
    void tick() {
        this.now += 1.0;
    }

    double now() {
        return this.now;
    }

    void stop() {
        this.running = false;
    }
}
