package com.rinkynooble.shaderscompanion.client.world;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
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
}
