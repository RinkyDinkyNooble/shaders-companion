package com.rinkynooble.shaderscompanion.client.world;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RingWindowTest {
    private static final int[][] SIZES = {{4, 8, 4}, {8, 8, 8}, {16, 8, 16}, {32, 1, 32}, {5, 3, 7}, {1, 1, 1}};

    private record Cell(int x, int y, int z) {
    }

    private static Cell cell(RingWindow window, int i, Cell middle) {
        return new Cell(middle.x + window.x(i), middle.y + window.y(i), middle.z + window.z(i));
    }

    @Test
    void everyCellOfAWindowHasASlotOfItsOwn() {
        Random random = new Random(1);
        for (int[] size : SIZES) {
            RingWindow window = new RingWindow(size[0], size[1], size[2]);
            for (int round = 0; round < 50; round++) {
                Cell middle = new Cell(random.nextInt(400) - 200, random.nextInt(40) - 20, random.nextInt(400) - 200);
                Set<Cell> cells = new HashSet<>();
                Set<Integer> slots = new HashSet<>();
                for (int i = 0; i < window.cells(); i++) {
                    Cell cell = cell(window, i, middle);
                    cells.add(cell);
                    slots.add(window.take(cell.x, cell.y, cell.z));
                }
                assertEquals(size[0] * size[1] * size[2], cells.size());
                assertEquals(cells.size(), slots.size());
                assertTrue(slots.stream().allMatch(slot -> slot >= 0 && slot < window.cells()));
            }
        }
    }

    @Test
    void theWindowIsTheCellsWithinReach() {
        for (int[] size : SIZES) {
            RingWindow window = new RingWindow(size[0], size[1], size[2]);
            Set<Cell> cells = new HashSet<>();
            for (int i = 0; i < window.cells(); i++) {
                cells.add(cell(window, i, new Cell(0, 0, 0)));
            }
            for (int x = -20; x <= 20; x++) {
                for (int y = -6; y <= 6; y++) {
                    for (int z = -20; z <= 20; z++) {
                        assertEquals(cells.contains(new Cell(x, y, z)), window.reaches(x, y, z), x + " " + y + " " + z);
                    }
                }
            }
        }
    }

    @Test
    void cellsComeNearestFirst() {
        for (int[] size : SIZES) {
            RingWindow window = new RingWindow(size[0], size[1], size[2]);
            double last = 0.0;
            for (int i = 0; i < window.cells(); i++) {
                // The window's centre, from its middle cell's lower corner
                double x = window.x(i) + 0.5 - (size[0] % 2) * 0.5;
                double y = window.y(i) + 0.5 - (size[1] % 2) * 0.5;
                double z = window.z(i) + 0.5 - (size[2] % 2) * 0.5;
                double distance = x * x + y * y + z * z;
                assertTrue(distance >= last);
                last = distance;
            }
        }
    }

    @Test
    void aCellAWindowAwayIsNotTakenForTheOneHeld() {
        for (int[] size : SIZES) {
            RingWindow window = new RingWindow(size[0], size[1], size[2]);
            assertEquals(-1, window.find(0, 0, 0));
            int slot = window.take(-3, 2, 7);
            assertEquals(slot, window.find(-3, 2, 7));
            for (int[] away : new int[][]{{size[0], 0, 0}, {0, -size[1], 0}, {0, 0, 3 * size[2]}, {-size[0], size[1], size[2]}}) {
                assertEquals(-1, window.find(-3 + away[0], 2 + away[1], 7 + away[2]));
            }
            assertEquals(slot, window.take(-3 + size[0], 2, 7));
            assertEquals(-1, window.find(-3, 2, 7));
            window.clear();
            assertEquals(-1, window.find(-3 + size[0], 2, 7));
        }
    }

    @Test
    void aColumnFindsItsCellsAtAnyHeight() {
        RingWindow window = new RingWindow(8, 8, 8);
        Set<Integer> slots = new HashSet<>();
        // Two cells of the column, one of them far up, and one of the column a window away
        slots.add(window.take(-5, -4, 3));
        slots.add(window.take(-5, 309, 3));
        window.take(-5 + 8, -2, 3);
        Set<Integer> found = new HashSet<>();
        for (int i = 0; i < 8; i++) {
            found.add(window.findInColumn(-5, i, 3));
        }
        found.remove(-1);
        assertEquals(slots, found);
    }

    /** A walk with jumps: what the window says it holds is what was last put there, whatever was asked before. */
    @Test
    void itHoldsWhatWasReadLastOnAWalk() {
        Random random = new Random(2);
        for (int[] size : List.of(SIZES[0], SIZES[1], SIZES[3], SIZES[4])) {
            RingWindow window = new RingWindow(size[0], size[1], size[2]);
            int[] contents = new int[window.cells()];
            Map<Cell, Integer> read = new HashMap<>();
            Cell middle = new Cell(0, 0, 0);
            int stamp = 0;
            for (int step = 0; step < 400; step++) {
                int far = random.nextInt(20) == 0 ? 40 : 1;
                middle = new Cell(middle.x + random.nextInt(2 * far + 1) - far, middle.y + random.nextInt(3) - 1, middle.z + random.nextInt(2 * far + 1) - far);
                // A budget leaves some cells unread
                int budget = random.nextInt(window.cells() + 1);
                for (int i = 0; i < window.cells(); i++) {
                    Cell cell = cell(window, i, middle);
                    int slot = window.find(cell.x, cell.y, cell.z);
                    if (slot >= 0) {
                        assertEquals(read.get(cell), contents[slot]);
                    } else if (budget-- > 0) {
                        slot = window.take(cell.x, cell.y, cell.z);
                        contents[slot] = ++stamp;
                        read.put(cell, stamp);
                        assertNotEquals(-1, window.find(cell.x, cell.y, cell.z));
                    }
                }
            }
        }
    }
}
