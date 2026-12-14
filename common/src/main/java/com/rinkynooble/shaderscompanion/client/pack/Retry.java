package com.rinkynooble.shaderscompanion.client.pack;

/**
 * When something that failed may run again: {@link #FIRST_DELAY} after an error, {@link #GROWTH} times as long after each
 * further one, and no more after {@link #TRIES} of them. A long run without an error wipes the slate. Times are
 * {@link System#nanoTime}'s.
 */
final class Retry {
    /** Errors after which it gives up. */
    static final int TRIES = 5;
    static final long FIRST_DELAY = 5_000_000_000L;
    static final int GROWTH = 4;
    /** An error this long after the last one counts as the first. */
    static final long FORGIVEN = 600_000_000_000L;

    private int errors;
    private long lastError;
    private long delay;

    /** It failed. */
    void failed(long now) {
        this.errors = this.errors > 0 && now - this.lastError >= FORGIVEN ? 1 : this.errors + 1;
        this.lastError = now;
        this.delay = FIRST_DELAY;
        for (int i = 1; i < this.errors; i++) {
            this.delay *= GROWTH;
        }
    }

    /** Whether it may run. */
    boolean due(long now) {
        return this.errors == 0 || !this.gaveUp() && now - this.lastError >= this.delay;
    }

    /** Whether it failed too often to be tried again ({@link #startOver} aside). */
    boolean gaveUp() {
        return this.errors >= TRIES;
    }

    /** Seconds until it may run, rounded up; 0 when it may. */
    long secondsLeft(long now) {
        return this.due(now) ? 0L : (this.delay - (now - this.lastError) + 999_999_999L) / 1_000_000_000L;
    }

    /** What made it fail may be gone (another world, another shader pack): no more waiting, unless it gave up. */
    void hurry() {
        this.delay = 0L;
    }

    /** The player asks for it: as if it had never failed. */
    void startOver() {
        this.errors = 0;
    }
}
