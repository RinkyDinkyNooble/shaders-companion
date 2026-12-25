package com.rinkynooble.shaderscompanion.client.view;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DistantViewTest {
    /** The far terrain's ground reaches the top of its voxels; what stands on the ground is raised to it. */
    @Test
    void whatStandsOnCoarseGroundIsRaisedToItsTop() {
        assertEquals(0.0, DistantView.raise(65.0, 1), "whole blocks near the chunk terrain");
        assertEquals(0.5, DistantView.raise(64.5, 1), 1e-9, "a slab counts as a whole one");
        assertEquals(1.0, DistantView.raise(65.0, 2), 1e-9);
        assertEquals(3.0, DistantView.raise(65.0, 4), 1e-9);
        assertEquals(0.0, DistantView.raise(64.0, 4), 1e-9);
        assertEquals(0.0, DistantView.raise(64.03125, 4), 1e-9, "a hair above the top");
        assertEquals(2.0, DistantView.raise(-62.0, 4), 1e-9);
        assertEquals(0.0, DistantView.raise(Double.NaN, 4), "in the air");
    }
}
