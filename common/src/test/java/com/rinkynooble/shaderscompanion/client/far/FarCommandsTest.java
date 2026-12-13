package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** How many draw commands a region holds, and how many are drawn where the GPU can't say how many there are. */
class FarCommandsTest {
    @Test
    void aRegionHoldsItsShareOfEveryRecord() {
        assertEquals(4096, FarCommands.regionSize(100, 6));
        assertEquals(24_576, FarCommands.regionSize(4096, 6));
        assertEquals(0, FarCommands.regionSize(5001, 3) % 64);
        assertTrue(FarCommands.regionSize(5001, 3) >= 5001 * 3);
    }

    /** The far shadow map is drawn and counted only now and then: it mustn't take a hundred times to come down from the whole region. */
    @Test
    void theFirstCountIsTakenAtOnce() {
        FarCommands.Estimate estimate = new FarCommands.Estimate();
        estimate.start(98_304);
        assertEquals(98_304, estimate.commands(), "nothing known: all");
        estimate.count(3_000);
        assertEquals(6_000, estimate.commands());
        estimate.start(196_608);
        assertEquals(196_608, estimate.commands());
        estimate.count(0);
        assertEquals(4096, estimate.commands());
    }

    @Test
    void laterItGoesUpAtOnceAndDownSlowly() {
        FarCommands.Estimate estimate = new FarCommands.Estimate();
        estimate.start(30_000);
        estimate.count(5_000);
        estimate.count(9_000);
        assertEquals(18_000, estimate.commands());
        int before = estimate.commands();
        // A look at the ground for a moment
        for (int frame = 0; frame < 30; frame++) {
            estimate.count(100);
            assertTrue(estimate.commands() < before && estimate.commands() >= before - before / 64);
            before = estimate.commands();
        }
        assertTrue(before > 9_000);
        for (int frame = 0; frame < 300; frame++) {
            estimate.count(100);
        }
        assertEquals(4096, estimate.commands());
        estimate.count(1_000_000);
        assertEquals(30_000, estimate.commands(), "no more than there is room for");
    }
}
