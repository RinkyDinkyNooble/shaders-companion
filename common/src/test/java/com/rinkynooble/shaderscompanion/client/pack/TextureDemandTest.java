package com.rinkynooble.shaderscompanion.client.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TextureDemandTest {
    private final TextureDemand demand = new TextureDemand();

    private void packReads() {
        assertEquals(7, demand.counting(() -> 7).getAsInt());
    }

    @Test
    void requestsFromBeforeDontCount() {
        packReads();
        assertFalse(demand.update());
        assertFalse(demand.update());
        packReads();
        assertTrue(demand.update());
    }

    @Test
    void aTextureThatNeedsAnothersCountsForBoth() {
        TextureDemand other = new TextureDemand();
        demand.update();
        other.update();
        other.asked();
        assertFalse(demand.update());
        assertTrue(other.update());
        other.reset();
        other.update();
        demand.counting(other.counting(() -> 7)).getAsInt();
        assertTrue(demand.update());
        assertTrue(other.update());
    }

    @Test
    void itLastsThirtyFramesWithoutARequest() {
        demand.update();
        packReads();
        assertTrue(demand.update());
        for (int frame = 1; frame <= 30; frame++) {
            assertTrue(demand.update(), "frame " + frame);
        }
        assertFalse(demand.update());
        assertFalse(demand.wanted());
        packReads();
        assertTrue(demand.update());
    }

    @Test
    void startedOverItWaitsForANewRequest() {
        demand.update();
        packReads();
        assertTrue(demand.update());
        demand.reset();
        packReads();
        assertFalse(demand.update());
        packReads();
        assertTrue(demand.update());
    }
}
