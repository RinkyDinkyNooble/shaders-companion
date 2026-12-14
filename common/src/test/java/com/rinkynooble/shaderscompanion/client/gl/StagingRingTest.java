package com.rinkynooble.shaderscompanion.client.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Random;
import org.junit.jupiter.api.Test;

class StagingRingTest {
    private record Frame(long end, int[][] places) {
    }

    /** No place overlaps one the GPU hasn't read yet, however far behind it is, and nothing stays blocked once it has caught up. */
    @Test
    void placesInFlightAreNeverHandedOutAgain() {
        Random random = new Random(50);
        int size = 1000;
        StagingRing.Space space = new StagingRing.Space(size);
        Deque<Frame> flying = new ArrayDeque<>();
        boolean[] used = new boolean[size];
        int refused = 0;
        for (int frame = 0; frame < 20_000; frame++) {
            int[][] places = new int[random.nextInt(4)][];
            for (int i = 0; i < places.length; i++) {
                int ints = 1 + random.nextInt(i == 0 ? 400 : 60);
                int at = space.take(ints);
                if (at < 0) {
                    refused++;
                    places[i] = new int[2];
                    continue;
                }
                assertTrue(at >= 0 && at + ints <= size, "one piece");
                for (int k = at; k < at + ints; k++) {
                    assertTrue(!used[k], "in use");
                    used[k] = true;
                }
                places[i] = new int[]{at, ints};
            }
            flying.add(new Frame(space.written(), places));
            while (flying.size() > 1 + random.nextInt(4)) {
                Frame done = flying.poll();
                space.freed = done.end;
                for (int[] place : done.places) {
                    for (int k = place[0]; k < place[0] + place[1]; k++) {
                        used[k] = false;
                    }
                }
            }
        }
        assertTrue(refused > 0, "the ring was full at times");
        space.freed = space.written();
        assertEquals(-1, space.take(size + 1));
        // Half a ring always fits in one piece once everything is read
        assertTrue(space.take(size / 2) >= 0);
    }
}
