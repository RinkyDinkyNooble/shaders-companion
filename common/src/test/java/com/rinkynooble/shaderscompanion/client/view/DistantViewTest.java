package com.rinkynooble.shaderscompanion.client.view;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DistantViewTest {
    /** The far terrain's ground reaches the top of its voxels; what stands on the ground is raised to it. */
    @Test
    void whatStandsOnCoarseGroundIsRaisedToItsTop() {
        double k = 250.0;
        assertEquals(0.0, DistantView.raise(65.0, 200.0, k), "whole blocks near the chunk terrain");
        assertEquals(0.5, DistantView.raise(64.5, 200.0, k), 1e-9, "a slab counts as a whole one");
        assertEquals(1.0, DistantView.raise(65.0, 600.0, k), 1e-9, "voxels of 2");
        assertEquals(3.0, DistantView.raise(65.0, 1100.0, k), 1e-9, "voxels of 4");
        assertEquals(0.0, DistantView.raise(64.0, 1100.0, k), 1e-9);
        assertEquals(0.0, DistantView.raise(64.03125, 1100.0, k), 1e-9, "a hair above the top");
        assertEquals(2.0, DistantView.raise(-62.0, 1100.0, k), 1e-9);
        assertEquals(0.0, DistantView.raise(Double.NaN, 1100.0, k), "in the air");
    }
}
