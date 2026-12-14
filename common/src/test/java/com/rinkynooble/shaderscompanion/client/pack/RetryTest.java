package com.rinkynooble.shaderscompanion.client.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RetryTest {
    private static final long SECOND = 1_000_000_000L;
    /** System.nanoTime may be negative and may overflow. */
    private static final long START = Long.MAX_VALUE - 7 * SECOND;

    private final Retry retry = new Retry();

    /** Fails each time it may run, and returns the seconds it waited in between. */
    private long[] failUntilItGivesUp() {
        long[] waits = new long[Retry.TRIES - 1];
        long now = START;
        for (int i = 0; i < waits.length; i++) {
            this.retry.failed(now);
            waits[i] = this.retry.secondsLeft(now);
            assertFalse(this.retry.due(now + waits[i] * SECOND - 1));
            now += waits[i] * SECOND;
            assertTrue(this.retry.due(now));
        }
        this.retry.failed(now);
        return waits;
    }

    @Test
    void itMayRunFromTheStart() {
        assertTrue(this.retry.due(START));
        assertFalse(this.retry.gaveUp());
        assertEquals(0, this.retry.secondsLeft(START));
    }

    @Test
    void itWaitsLongerAfterEachErrorAndThenGivesUp() {
        long[] waits = this.failUntilItGivesUp();
        assertEquals(5, waits[0]);
        for (int i = 1; i < waits.length; i++) {
            assertEquals(waits[i - 1] * Retry.GROWTH, waits[i]);
        }
        assertTrue(this.retry.gaveUp());
        assertFalse(this.retry.due(START + 100_000 * SECOND));
    }

    @Test
    void anotherWorldEndsTheWaitButCountsTheErrors() {
        for (int i = 1; i < Retry.TRIES; i++) {
            this.retry.failed(START);
            assertFalse(this.retry.due(START));
            this.retry.hurry();
            assertTrue(this.retry.due(START));
        }
        this.retry.failed(START);
        this.retry.hurry();
        assertTrue(this.retry.gaveUp());
        assertFalse(this.retry.due(START));
    }

    @Test
    void thePlayerCanStartItOverAfterItGaveUp() {
        this.failUntilItGivesUp();
        this.retry.startOver();
        assertFalse(this.retry.gaveUp());
        assertTrue(this.retry.due(START));
        this.retry.failed(START);
        assertEquals(5, this.retry.secondsLeft(START));
    }

    @Test
    void errorsLongPastDoNotCount() {
        long now = START;
        for (int i = 0; i < 3 * Retry.TRIES; i++) {
            this.retry.failed(now);
            assertEquals(5, this.retry.secondsLeft(now));
            now += Retry.FORGIVEN;
        }
        assertFalse(this.retry.gaveUp());
    }
}
