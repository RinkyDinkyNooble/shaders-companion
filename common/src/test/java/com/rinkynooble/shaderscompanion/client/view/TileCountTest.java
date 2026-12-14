package com.rinkynooble.shaderscompanion.client.view;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TileCountTest {
    private static final long SECOND = 1_000_000_000L;
    private static final long LATER = TileCount.KEEP_NANOS + 1;

    private final TileCount tiles = new TileCount();

    @Test
    void moreComeAtOnce() {
        assertEquals(1, tiles.forPlanes(1, 0));
        assertEquals(4, tiles.forPlanes(4, 1));
    }

    @Test
    void theyGoOneByOneWhenNotNeededForAWhile() {
        long now = 0;
        tiles.forPlanes(3, now);
        assertEquals(3, tiles.forPlanes(1, now += TileCount.KEEP_NANOS));
        assertEquals(2, tiles.forPlanes(1, now += 1));
        assertEquals(2, tiles.forPlanes(1, now += TileCount.KEEP_NANOS));
        assertEquals(1, tiles.forPlanes(1, now += 1));
        assertEquals(1, tiles.forPlanes(1, now += LATER));
        assertEquals(1, tiles.forPlanes(0, now += SECOND));
        assertEquals(0, tiles.forPlanes(0, now + LATER));
    }

    @Test
    void aPlaneThatComesAndGoesKeepsItsTile() {
        for (long now = 0; now < 60 * SECOND; now += SECOND) {
            assertEquals(2, tiles.forPlanes(now % (9 * SECOND) == 0 ? 2 : 1, now));
        }
    }

    @Test
    void freedTexturesHoldNone() {
        tiles.forPlanes(3, 0);
        tiles.clear();
        assertEquals(1, tiles.forPlanes(1, 1));
    }
}
