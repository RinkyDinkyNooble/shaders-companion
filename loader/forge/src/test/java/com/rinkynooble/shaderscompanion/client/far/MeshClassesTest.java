package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class MeshClassesTest {
    @Test
    void aBlockGoneWithItsModIsDrawnAsAir() {
        assertEquals(VoxelClass.AIR, MeshClasses.classOf(null, (byte) 0));
    }
}
