package com.rinkynooble.shaderscompanion.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TextureDemandTest {
    private final TextureDemand demand = new TextureDemand(CompanionTexture.RAIN);

    private static void packReads() {
        CompanionTexture.countRequest(CompanionTexture.RAIN);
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
    void anotherGroupsRequestsDontCount() {
        demand.update();
        CompanionTexture.countRequest(CompanionTexture.CLOUDS);
        assertFalse(demand.update());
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
