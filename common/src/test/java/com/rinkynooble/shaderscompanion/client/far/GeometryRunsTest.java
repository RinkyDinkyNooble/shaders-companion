package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class GeometryRunsTest {
    private record Run(int start, int units) {
    }

    /** Runs never overlap or leave the buffer, the count is right, and free neighbours are one run. */
    @Test
    void runsNeverOverlapAndFreeNeighboursJoin() {
        Random random = new Random(30);
        GeometryRuns runs = new GeometryRuns();
        runs.grow(500);
        Run[] owner = new Run[2000];
        List<Run> taken = new ArrayList<>();
        int used = 0;
        for (int step = 0; step < 20_000; step++) {
            if (step == 5_000 || step == 12_000) {
                runs.grow(runs.size() * 2);
            }
            if (random.nextInt(100) < (step / 2_000 % 2 == 0 ? 70 : 35)) {
                int units = 1 + random.nextInt(random.nextInt(10) == 0 ? 120 : 12);
                int start = runs.take(units);
                if (start < 0) {
                    assertTrue(longestFree(owner, runs.size()) < units, "there was room for " + units);
                } else {
                    Run run = new Run(start, units);
                    for (int i = start; i < start + units; i++) {
                        assertNull(owner[i], "unit " + i + " has two owners");
                        owner[i] = run;
                    }
                    assertTrue(start + units <= runs.size());
                    taken.add(run);
                    used += units;
                }
            } else if (!taken.isEmpty()) {
                Run run = taken.remove(random.nextInt(taken.size()));
                for (int i = run.start; i < run.start + run.units; i++) {
                    owner[i] = null;
                }
                runs.giveBack(run.start, run.units);
                used -= run.units;
            }
            assertEquals(used, runs.used());
        }
        int gaps = 0;
        for (int i = 0; i < runs.size(); i++) {
            gaps += owner[i] == null && (i == 0 || owner[i - 1] != null) ? 1 : 0;
        }
        assertEquals(gaps, runs.freeRuns());
        for (Run run : taken) {
            runs.giveBack(run.start, run.units);
        }
        assertEquals(1, runs.freeRuns());
        assertEquals(0, runs.take(runs.size()));
        runs.clear();
        assertEquals(0, runs.take(runs.size()));
    }

    @Test
    void aRunCanBeTakenWhereItIsFree() {
        GeometryRuns runs = new GeometryRuns();
        runs.grow(100);
        runs.takeAt(40, 20);
        assertEquals(2, runs.freeRuns());
        assertThrows(IllegalArgumentException.class, () -> runs.takeAt(30, 11));
        runs.takeAt(0, 40);
        runs.takeAt(60, 40);
        assertEquals(0, runs.freeRuns());
        assertEquals(100, runs.used());
        runs.giveBack(30, 50);
        assertEquals(30, runs.take(50));
    }

    private static int longestFree(Run[] owner, int size) {
        int longest = 0;
        int length = 0;
        for (int i = 0; i < size; i++) {
            length = owner[i] == null ? length + 1 : 0;
            longest = Math.max(longest, length);
        }
        return longest;
    }
}
