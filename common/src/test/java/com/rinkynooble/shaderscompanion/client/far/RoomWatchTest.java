package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RoomWatchTest {
    private static final long SECOND = 1_000_000_000L;
    private final RoomWatch watch = new RoomWatch();
    private int looks;

    private boolean over(int seconds, boolean room) {
        return watch.over(seconds * SECOND, () -> {
            looks++;
            if (room) {
                watch.found();
            }
        });
    }

    @Test
    void theServerIsAskedAgainOnceThereIsRoom() {
        assertFalse(over(1000, true), "nobody waits");
        watch.start(1000 * SECOND);
        assertFalse(over(1020, true));
        assertEquals(0, looks);
        assertFalse(over(1031, false));
        assertFalse(over(1032, true));
        assertEquals(1, looks, "every 30 seconds");
        assertFalse(over(1062, true), "found, and seen in the next tick");
        assertTrue(over(1063, false));
        assertFalse(over(1064, true), "once");
        // Nearly full again, and then another level
        watch.start(1100 * SECOND);
        assertFalse(over(1101, true));
        watch.stop();
        assertFalse(over(1200, true));
        assertEquals(2, looks);
    }
}
