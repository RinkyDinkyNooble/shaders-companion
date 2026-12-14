package com.rinkynooble.shaderscompanion.client.world;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class MoversTest {
    @Test
    void inACrowdTheStrongestCount() {
        assertEquals(List.of(9, 8, 5), Movers.strongest(List.of(3, 1, 8, 2, 5, 9, 4), 3, Integer::doubleValue));
    }

    @Test
    void everyoneCountsWhileThereIsRoom() {
        assertEquals(List.of(3, 1, 8), Movers.strongest(List.of(3, 1, 8), 3, Integer::doubleValue));
    }

    @Test
    void theNearestRotorCountsFirst() {
        AirSources.Source far = rotor(40);
        AirSources.Source near = rotor(3);
        assertEquals(List.of(near), Movers.strongest(List.of(far, near), 1, Vec3.ZERO));
    }

    private static AirSources.Source rotor(double x) {
        return new AirSources.Source(new Vec3(x, 0, 0), new Vec3(0, -1, 0), 8, 4, 0.25);
    }
}
